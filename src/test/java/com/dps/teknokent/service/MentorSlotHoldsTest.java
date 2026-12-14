package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MeetingProposal;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingProposalRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.util.MeetingSlotTimes;

class MentorSlotHoldsTest {

	private static final UUID MENTOR_ID = UUID.randomUUID();
	private static final Instant HELD = MeetingSlotTimes.parseMachineSlot("2099-03-04T17:00");
	private static final Instant BOOKED = MeetingSlotTimes.parseMachineSlot("2099-03-05T17:00");
	private static final Instant FREE = MeetingSlotTimes.parseMachineSlot("2099-03-06T17:00");

	private final MentorshipRequestRepository requests = mock(MentorshipRequestRepository.class);
	private final MeetingRepository meetings = mock(MeetingRepository.class);
	private final MentorAvailabilitySlotRepository slots = mock(MentorAvailabilitySlotRepository.class);
	private final AppUserRepository users = mock(AppUserRepository.class);
	private final MeetingProposalRepository proposals = mock(MeetingProposalRepository.class);
	private final MentorSlotHolds holds = new MentorSlotHolds(requests, meetings, slots, users, proposals);

	@Test
	void anOpenPeerRequestHoldsTheTimeItsStudentPickedAndOnlyOpenOnesAreAsked() {
		when(requests.findByMentorIdAndStatusIn(eq(MENTOR_ID), any())).thenAnswer(call -> {
			Collection<MentorshipRequestStatus> statuses = call.getArgument(1);
			assertThat(statuses).containsExactlyInAnyOrder(MentorshipRequestStatus.PENDING,
					MentorshipRequestStatus.MORE_INFO_REQUESTED, MentorshipRequestStatus.COUNTER_PROPOSED);
			return List.of(request("preferredSlots:2099-03-04T17:00"), request(null), request("Merhaba"));
		});

		assertThat(holds.heldTimes(MENTOR_ID)).containsExactly(HELD);
		assertThat(holds.isTaken(MENTOR_ID, HELD)).isTrue();
		assertThat(holds.isTaken(MENTOR_ID, FREE)).isFalse();
	}

	@Test
	void aPendingTimeProposedForAPeerMatchHoldsItsMinuteForOneMentorAndForMany() {
		MeetingProposal proposal = new MeetingProposal();
		AppUser mentor = new AppUser();
		mentor.setId(MENTOR_ID);
		proposal.setMentor(mentor);
		proposal.setScheduledAt(BOOKED.plusSeconds(30));
		when(proposals.findPendingPeerByMentorIdIn(eq(List.of(MENTOR_ID)), any())).thenReturn(List.of(proposal));

		assertThat(holds.heldTimes(MENTOR_ID)).containsExactly(BOOKED);
		assertThat(holds.isTaken(MENTOR_ID, BOOKED)).isTrue();
		assertThat(holds.heldTimes(List.of(MENTOR_ID))).isEqualTo(Map.of(MENTOR_ID, Set.of(BOOKED)));
	}

	@Test
	void onlyAPeerRequestsOnePickedTimeHolds() {
		MentorshipRequest startup = request("preferredSlots:2099-03-05T17:00");
		startup.setSupportArea("Satış");
		MentorshipRequest label = request("preferredSlots:2099-03-05T17:00");
		label.setSupportArea("Kariyer ve Staj");
		when(requests.findByMentorIdAndStatusIn(eq(MENTOR_ID), any())).thenReturn(List.of(startup, label,
				request("preferredSlots:2099-03-04T17:00, 2099-03-06T17:00")));

		assertThat(holds.heldTimes(MENTOR_ID)).containsExactly(HELD);
	}

	@Test
	void aHoldRunsOutTwoDaysAfterTheRequest() {
		MentorshipRequest stale = request("preferredSlots:2099-03-05T17:00");
		stale.setCreatedAt(Instant.now().minus(MentorSlotHolds.HOLD_FOR).minusSeconds(60));
		MentorshipRequest fresh = request("preferredSlots:2099-03-04T17:00");
		fresh.setCreatedAt(Instant.now().minus(MentorSlotHolds.HOLD_FOR).plusSeconds(60));
		when(requests.findByMentorIdAndStatusIn(eq(MENTOR_ID), any())).thenReturn(List.of(stale, fresh));

		assertThat(MentorSlotHolds.HOLD_FOR.toHours()).isEqualTo(48);
		assertThat(holds.heldTimes(MENTOR_ID)).containsExactly(HELD);
	}

	@Test
	void aSlotStartingWithinTheHeldMinuteIsTaken() {
		when(requests.findByMentorIdAndStatusIn(eq(MENTOR_ID), any()))
				.thenReturn(List.of(request("preferredSlots:2099-03-04T17:00")));

		assertThat(holds.isTaken(MENTOR_ID, HELD.plusSeconds(30))).isTrue();
	}

	@Test
	void theLockIsTheMentorsRow() {
		holds.lock(MENTOR_ID);

		verify(users).findByIdForUpdate(MENTOR_ID);
	}

	@Test
	void aPairIsLockedLowerIdFirstWhicheverSideItIsAndOneRowOnce() {
		UUID lower = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID higher = UUID.fromString("00000000-0000-0000-0000-000000000002");

		holds.lockPair(higher, lower);
		holds.lockPair(lower, higher);
		holds.lockPair(lower, lower);

		InOrder order = inOrder(users);
		order.verify(users).findByIdForUpdate(lower);
		order.verify(users).findByIdForUpdate(higher);
		order.verify(users).findByIdForUpdate(lower);
		order.verify(users).findByIdForUpdate(higher);
		order.verify(users).findByIdForUpdate(lower);
		verifyNoMoreInteractions(users);
	}

	@Test
	void aBookedMeetingTakesItsTime() {
		when(meetings.existsByMentorIdAndScheduledAtAndStatus(MENTOR_ID, BOOKED, MeetingStatus.SCHEDULED))
				.thenReturn(true);

		assertThat(holds.isTaken(MENTOR_ID, BOOKED)).isTrue();
	}

	@Test
	void theFreeSlotsLeaveOutHeldAndBookedTimesAndStartAfterTheBookingLead() {
		when(requests.findByMentorIdAndStatusIn(eq(MENTOR_ID), any()))
				.thenReturn(List.of(request("preferredSlots:2099-03-04T17:00")));
		when(meetings.existsByMentorIdAndScheduledAtAndStatus(MENTOR_ID, BOOKED, MeetingStatus.SCHEDULED))
				.thenReturn(true);
		MentorAvailabilitySlot free = slot(FREE);
		Instant leadFromNow = Instant.now().plus(MeetingSlotTimes.MIN_BOOKING_LEAD).minus(Duration.ofMinutes(1));
		when(slots.findByMentorIdAndStartsAtAfterOrderByStartsAtAsc(eq(MENTOR_ID), any())).thenAnswer(call -> {
			Instant after = call.getArgument(1);
			assertThat(after).isAfter(leadFromNow);
			return List.of(slot(HELD), slot(BOOKED), free);
		});

		assertThat(holds.freeSlots(MENTOR_ID)).containsExactly(free);
	}

	@Test
	void manyMentorsHeldTimesComeFromOneQueryGroupedByMentor() {
		UUID other = UUID.randomUUID();
		UUID idle = UUID.randomUUID();
		Instant holdStart = Instant.now().minus(MentorSlotHolds.HOLD_FOR);
		when(requests.findByMentorIdInAndStatusInAndCreatedAtAfter(any(), any(), any())).thenAnswer(call -> {
			Instant since = call.getArgument(2);
			assertThat(since).isBetween(holdStart, holdStart.plusSeconds(60));
			return List.of(requestFor(MENTOR_ID, "preferredSlots:2099-03-04T17:00"),
					requestFor(other, "preferredSlots:2099-03-05T17:00"), requestFor(other, "Merhaba"));
		});

		assertThat(holds.heldTimes(List.of(MENTOR_ID, other, idle))).containsOnly(
				Map.entry(MENTOR_ID, Set.of(HELD)), Map.entry(other, Set.of(BOOKED)));
		assertThat(holds.heldTimes(List.of())).isEmpty();
	}

	@Test
	void aRequestHoldsNothingOnceAnsweredOrAfterTheHold() {
		Instant now = Instant.now();
		MentorshipRequest open = request("preferredSlots:2099-03-04T17:00");
		MentorshipRequest accepted = request("preferredSlots:2099-03-04T17:00");
		accepted.setStatus(MentorshipRequestStatus.ACCEPTED);
		MentorshipRequest stale = request("preferredSlots:2099-03-04T17:00");
		stale.setCreatedAt(now.minus(MentorSlotHolds.HOLD_FOR).minusSeconds(1));

		assertThat(MentorSlotHolds.heldTime(open, now)).contains(HELD);
		assertThat(MentorSlotHolds.heldTime(accepted, now)).isEmpty();
		assertThat(MentorSlotHolds.heldTime(stale, now)).isEmpty();
	}

	@Test
	void aMentorWhoseOnlyFreeTimeInTheWindowIsHeldIsNotFree() {
		UUID heldOnly = UUID.randomUUID();
		UUID heldAndFree = UUID.randomUUID();
		UUID noHolds = UUID.randomUUID();
		Instant from = Instant.parse("2099-03-01T00:00:00Z");
		Instant until = from.plus(Duration.ofDays(7));
		List<UUID> asked = List.of(heldOnly, heldAndFree, noHolds);
		when(slots.findMentorIdsWithFreeSlotBetween(asked, from, until, MeetingStatus.SCHEDULED))
				.thenReturn(asked);
		when(requests.findByMentorIdInAndStatusInAndCreatedAtAfter(any(), any(), any())).thenReturn(List.of(
				requestFor(heldOnly, "preferredSlots:2099-03-04T17:00"),
				requestFor(heldAndFree, "preferredSlots:2099-03-04T17:00")));
		when(slots.findUnbookedSlotsBetween(any(), eq(from), eq(until), eq(MeetingStatus.SCHEDULED)))
				.thenAnswer(call -> {
					Collection<UUID> ids = call.getArgument(0);
					assertThat(ids).containsExactlyInAnyOrder(heldOnly, heldAndFree);
					return List.of(slot(heldOnly, HELD), slot(heldAndFree, HELD), slot(heldAndFree, FREE));
				});

		assertThat(holds.withFreeSlotBetween(asked, from, until)).containsExactlyInAnyOrder(heldAndFree, noHolds);
	}

	@Test
	void withoutHoldsTheFreeMentorsNeedNoSecondQuery() {
		Instant from = Instant.parse("2099-03-01T00:00:00Z");
		Instant until = from.plus(Duration.ofDays(7));
		when(slots.findMentorIdsWithFreeSlotBetween(List.of(MENTOR_ID), from, until, MeetingStatus.SCHEDULED))
				.thenReturn(List.of(MENTOR_ID));

		assertThat(holds.withFreeSlotBetween(List.of(MENTOR_ID), from, until)).containsExactly(MENTOR_ID);
		assertThat(holds.withFreeSlotBetween(List.of(), from, until)).isEmpty();
		verify(slots, never()).findUnbookedSlotsBetween(any(), any(), any(), any());
	}

	@Test
	void aMeetingRunsForTheMentorsSlotThereOrTheDefaultWithoutOne() {
		when(slots.findFirstByMentorIdAndStartsAt(MENTOR_ID, FREE)).thenReturn(Optional.of(slot(FREE)));

		assertThat(holds.minutesAt(MENTOR_ID, FREE)).isEqualTo(30);
		assertThat(holds.minutesAt(MENTOR_ID, HELD)).isEqualTo(MentorSlotHolds.DEFAULT_MINUTES);
	}

	private static MentorshipRequest requestFor(UUID mentorId, String requesterMessage) {
		AppUser mentor = new AppUser();
		mentor.setId(mentorId);
		MentorshipRequest request = request(requesterMessage);
		request.setMentor(mentor);
		return request;
	}

	private static MentorAvailabilitySlot slot(UUID mentorId, Instant startsAt) {
		MentorAvailabilitySlot slot = slot(startsAt);
		slot.getMentor().setId(mentorId);
		return slot;
	}

	private static MentorshipRequest request(String requesterMessage) {
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setSupportArea("CAREER_INTERNSHIP");
		request.setCreatedAt(Instant.now());
		request.setRequesterMessage(requesterMessage);
		request.setStatus(MentorshipRequestStatus.PENDING);
		return request;
	}

	private static MentorAvailabilitySlot slot(Instant startsAt) {
		AppUser mentor = new AppUser();
		mentor.setId(MENTOR_ID);
		MentorAvailabilitySlot slot = new MentorAvailabilitySlot();
		slot.setId(UUID.randomUUID());
		slot.setMentor(mentor);
		slot.setStartsAt(startsAt);
		slot.setDurationMinutes(30);
		return slot;
	}
}
