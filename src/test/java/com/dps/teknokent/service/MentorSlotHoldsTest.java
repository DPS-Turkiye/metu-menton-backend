package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.repository.AppUserRepository;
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
	private final MentorSlotHolds holds = new MentorSlotHolds(requests, meetings, slots, users);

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
