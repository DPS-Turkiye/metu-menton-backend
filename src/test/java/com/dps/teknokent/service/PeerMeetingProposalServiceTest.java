package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.dps.teknokent.domain.MeetingProposalStatus;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.dto.responses.MentorAvailabilitySlotResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingProposal;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingProposalRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;

class PeerMeetingProposalServiceTest {

	private final PeerMentoringService peerMentoring = mock(PeerMentoringService.class);
	private final MentorshipRequestRepository requests = mock(MentorshipRequestRepository.class);
	private final MeetingProposalRepository proposals = mock(MeetingProposalRepository.class);
	private final MeetingRepository meetings = mock(MeetingRepository.class);
	private final MentorAvailabilitySlotRepository slots = mock(MentorAvailabilitySlotRepository.class);
	private final MentorSlotHolds holds = mock(MentorSlotHolds.class);
	private final AppUserRepository users = mock(AppUserRepository.class);
	private final NotificationService notifications = mock(NotificationService.class);
	private final PeerMeetingProposalService service = new PeerMeetingProposalService(peerMentoring, requests,
			proposals, meetings, slots, holds, users, notifications, new PeerBusyTimes(meetings, proposals));

	private AppUser mentee;
	private AppUser mentor;
	private AppUser coordinator;
	private MentorshipRequest request;

	@BeforeEach
	void setUp() {
		mentee = user("Ayşe Mentee");
		mentor = user("Mert Mentor");
		coordinator = user("Koordinatör Kişi");
		Organization team = new Organization();
		team.setId(UUID.randomUUID());
		mentee.setOrganization(team);
		request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setRequester(mentee);
		request.setMentor(mentor);
		request.setOrganization(team);
		request.setSupportArea("CAREER_INTERNSHIP");
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		when(users.findById(coordinator.getId())).thenReturn(Optional.of(coordinator));
		when(requests.findStatusById(request.getId())).thenReturn(Optional.of(MentorshipRequestStatus.ACCEPTED));
		when(meetings.findNotCancelledByMentorshipRequestId(request.getId())).thenReturn(List.of());
		when(meetings.saveAndFlush(any(Meeting.class))).thenAnswer(call -> {
			Meeting meeting = call.getArgument(0);
			meeting.setId(UUID.randomUUID());
			return meeting;
		});
		when(proposals.save(any(MeetingProposal.class))).thenAnswer(call -> call.getArgument(0));
	}

	@Test
	void aNewTimeReplacesThePendingOneAndOnlyTheProposersSideIsIn() {
		MeetingProposal old = proposal(Instant.now().plus(Duration.ofDays(2)), coordinator.getId());
		when(proposals.findByMentorshipRequestIdAndStatus(request.getId(), MeetingProposalStatus.PENDING))
				.thenReturn(List.of(old));
		Instant at = Instant.now().plus(Duration.ofDays(3));

		MeetingProposal opened = service.open(request, mentee.getId(), at, 45, false, true);

		assertThat(old.getStatus()).isEqualTo(MeetingProposalStatus.WITHDRAWN);
		verify(proposals).saveAll(List.of(old));
		assertThat(opened.getStatus()).isEqualTo(MeetingProposalStatus.PENDING);
		assertThat(opened.getMentorshipRequest()).isSameAs(request);
		assertThat(opened.getMentor()).isSameAs(mentor);
		assertThat(opened.getScheduledAt()).isEqualTo(at);
		assertThat(opened.getMentorAcceptedAt()).isNull();
		assertThat(opened.getTeamAcceptedAt()).isNotNull();
		assertThat(opened.getTeamResponderId()).isEqualTo(mentee.getId());
		assertThat(opened.getProgramId()).isNull();
	}

	@Test
	void aSlotOfAnotherMentorOrOneTooSoonOrTakenIsRefused() {
		MentorAvailabilitySlot elses = slot(user("Başka Mentor"), Instant.now().plus(Duration.ofDays(2)));
		MentorAvailabilitySlot soon = slot(mentor, Instant.now().plus(Duration.ofMinutes(5)));
		MentorAvailabilitySlot taken = slot(mentor, Instant.now().plus(Duration.ofDays(2)));
		when(holds.isTaken(mentor.getId(), taken.getStartsAt())).thenReturn(true);

		assertThatThrownBy(() -> service.requireFreeSlot(mentor, mentee, elses.getId(), null))
				.isInstanceOf(ConflictException.class);
		assertThatThrownBy(() -> service.requireFreeSlot(mentor, mentee, UUID.randomUUID(), null))
				.isInstanceOf(ConflictException.class);
		assertThatThrownBy(() -> service.requireFreeSlot(mentor, mentee, soon.getId(), null))
				.isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> service.requireFreeSlot(mentor, mentee, taken.getId(), null))
				.isInstanceOf(ConflictException.class);
	}

	@Test
	void eitherStudentsOtherSessionOrHeldTimeClashesButTheMatchsOwnPendingTimeDoesNot() {
		Instant at = Instant.now().plus(Duration.ofDays(2)).truncatedTo(ChronoUnit.HOURS);
		MentorAvailabilitySlot free = slot(mentor, at);
		MeetingProposal own = proposal(at, coordinator.getId());
		when(proposals.findPendingPeerByMentorIdIn(eq(List.of(mentor.getId(), mentee.getId())), any()))
				.thenReturn(List.of(own));

		assertThat(service.requireFreeSlot(mentor, mentee, free.getId(), request.getId())).isSameAs(free);
		assertThatThrownBy(() -> service.requireFreeSlot(mentor, mentee, free.getId(), null))
				.isInstanceOf(ConflictException.class);

		Meeting elsewhere = new Meeting();
		elsewhere.setScheduledAt(at.plus(Duration.ofMinutes(30)));
		elsewhere.setDurationMinutes(45);
		when(proposals.findPendingPeerByMentorIdIn(any(), any())).thenReturn(List.of());
		when(meetings.findByOrganizationIdInAndStatusAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(
				eq(List.of(mentee.getOrganization().getId())), eq(MeetingStatus.SCHEDULED), any(), any()))
				.thenReturn(List.of(elsewhere));
		assertThatThrownBy(() -> service.requireFreeSlot(mentor, mentee, free.getId(), request.getId()))
				.isInstanceOf(ConflictException.class);
	}

	@Test
	void theFreeSlotsLeaveOutAnyThatOverlapEitherStudentsSessions() {
		Instant at = Instant.now().plus(Duration.ofDays(2)).truncatedTo(ChronoUnit.HOURS);
		MentorAvailabilitySlot clash = slot(mentor, at);
		MentorAvailabilitySlot after = slot(mentor, at.plus(Duration.ofHours(2)));
		when(holds.freeSlots(mentor.getId())).thenReturn(List.of(clash, after));
		Meeting asMentee = new Meeting();
		asMentee.setScheduledAt(at.minus(Duration.ofMinutes(15)));
		asMentee.setDurationMinutes(null);
		when(meetings.findByMentorIdInAndStatusAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(any(), any(),
				any(), any())).thenReturn(List.of(asMentee));

		assertThat(service.freeSlotsFor(mentor, mentee)).containsExactly(after);
	}

	@Test
	void bookingOnceBothAcceptedPutsTheSessionOnTheMatch() {
		MeetingProposal proposal = proposal(Instant.now().plus(Duration.ofDays(2)), coordinator.getId());

		UUID id = service.book(proposal);

		ArgumentCaptor<Meeting> saved = ArgumentCaptor.forClass(Meeting.class);
		verify(meetings).saveAndFlush(saved.capture());
		assertThat(saved.getValue().getId()).isEqualTo(id);
		assertThat(saved.getValue().getMentorshipRequest()).isSameAs(request);
		assertThat(saved.getValue().getScheduledAt()).isEqualTo(proposal.getScheduledAt());
		assertThat(saved.getValue().getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		verify(holds).lockPair(mentor.getId(), mentee.getId());
	}

	@Test
	void bookingIsRefusedWhenTheMatchEndedHasASessionIsPastOrTheMentorWasBookedMeanwhile() {
		MeetingProposal proposal = proposal(Instant.now().plus(Duration.ofDays(2)), coordinator.getId());

		when(requests.findStatusById(request.getId())).thenReturn(Optional.of(MentorshipRequestStatus.CANCELLED));
		assertThatThrownBy(() -> service.book(proposal)).isInstanceOf(ConflictException.class);
		when(requests.findStatusById(request.getId())).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.book(proposal)).isInstanceOf(ConflictException.class);

		when(requests.findStatusById(request.getId())).thenReturn(Optional.of(MentorshipRequestStatus.ACCEPTED));
		when(meetings.findNotCancelledByMentorshipRequestId(request.getId()))
				.thenReturn(List.of(sessionIn(Duration.ofDays(1))));
		assertThatThrownBy(() -> service.book(proposal)).isInstanceOf(ConflictException.class);

		when(meetings.findNotCancelledByMentorshipRequestId(request.getId())).thenReturn(List.of());
		MeetingProposal past = proposal(Instant.now().minus(Duration.ofMinutes(1)), coordinator.getId());
		assertThatThrownBy(() -> service.book(past)).isInstanceOf(ConflictException.class);

		// Either student booked into the time meanwhile, in any role, even starting at another minute.
		Meeting overlapping = new Meeting();
		overlapping.setScheduledAt(proposal.getScheduledAt().plus(Duration.ofMinutes(20)));
		overlapping.setDurationMinutes(45);
		when(meetings.findByMentorIdInAndStatusAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(
				eq(List.of(mentor.getId(), mentee.getId())), eq(MeetingStatus.SCHEDULED), any(), any()))
				.thenReturn(List.of(overlapping));
		assertThatThrownBy(() -> service.book(proposal)).isInstanceOf(ConflictException.class);
		verify(meetings, never()).saveAndFlush(any());
	}

	@Test
	void aPeerProposalIsAnsweredUnderBothStudentsLocksAndAnyOtherIsLeftAlone() {
		UUID peer = UUID.randomUUID();
		UUID menton = UUID.randomUUID();
		MeetingProposalRepository.PeerParties parties = mock(MeetingProposalRepository.PeerParties.class);
		when(parties.getMentorId()).thenReturn(mentor.getId());
		when(parties.getRequesterId()).thenReturn(mentee.getId());
		when(proposals.findPeerPartiesById(peer)).thenReturn(Optional.of(parties));
		when(proposals.findPeerPartiesById(menton)).thenReturn(Optional.empty());

		service.lockMatchOf(peer);
		service.lockMatchOf(menton);

		verify(holds).lockPair(mentor.getId(), mentee.getId());
		verifyNoMoreInteractions(holds);
	}

	@Test
	void eitherStudentOfAnAcceptedMatchSeesTheFreeTimesClearOfBothAndAnyoneElseNothing() {
		Instant at = Instant.now().plus(Duration.ofDays(2)).truncatedTo(ChronoUnit.HOURS);
		MentorAvailabilitySlot clash = slot(mentor, at);
		MentorAvailabilitySlot free = slot(mentor, at.plus(Duration.ofHours(3)));
		when(holds.freeSlots(mentor.getId())).thenReturn(List.of(clash, free));
		Meeting elsewhere = new Meeting();
		elsewhere.setScheduledAt(at);
		elsewhere.setDurationMinutes(45);
		when(meetings.findByMentorIdInAndStatusAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(any(), any(),
				any(), any())).thenReturn(List.of(elsewhere));
		when(requests.findById(request.getId())).thenReturn(Optional.of(request));
		AppUser outsider = user("Başka Biri");
		for (AppUser student : List.of(mentee, mentor, outsider)) {
			when(peerMentoring.requireStudent(student.getId())).thenReturn(student);
		}

		MentorAvailabilitySlotResponse offered = new MentorAvailabilitySlotResponse(free.getId(), free.getStartsAt(),
				free.getDurationMinutes(), false);
		assertThat(service.slotsFor(mentee.getId(), request.getId())).containsExactly(offered);
		assertThat(service.slotsFor(mentor.getId(), request.getId())).containsExactly(offered);
		assertThatThrownBy(() -> service.slotsFor(outsider.getId(), request.getId()))
				.isInstanceOf(ResourceNotFoundException.class);
		when(meetings.findNotCancelledByMentorshipRequestId(request.getId()))
				.thenReturn(List.of(sessionIn(Duration.ofDays(1))));
		assertThatThrownBy(() -> service.slotsFor(mentee.getId(), request.getId()))
				.isInstanceOf(ConflictException.class);
		// Once that session is over the two may look for the next one.
		when(meetings.findNotCancelledByMentorshipRequestId(request.getId()))
				.thenReturn(List.of(sessionIn(Duration.ofDays(-7))));
		assertThat(service.slotsFor(mentee.getId(), request.getId())).containsExactly(offered);
		request.setStatus(MentorshipRequestStatus.CANCELLED);
		assertThatThrownBy(() -> service.slotsFor(mentee.getId(), request.getId()))
				.isInstanceOf(ConflictException.class);
	}

	@Test
	void noNewTimeIsSuggestedToAnErasedAccount() {
		when(peerMentoring.requireStudent(mentee.getId())).thenReturn(mentee);
		when(requests.findPartiesById(request.getId())).thenAnswer(call -> Optional.of(partiesOf(request)));
		when(requests.findForUpdate(request.getId())).thenReturn(Optional.of(request));
		mentor.setStatus(UserAccountStatus.REJECTED);

		assertThatThrownBy(() -> service.suggest(mentee.getId(), request.getId(), UUID.randomUUID()))
				.isInstanceOf(ConflictException.class);
		verify(proposals, never()).save(any());
	}

	@Test
	void bothStudentsAndTheCoordinatorWhoProposedHearTheSessionIsBooked() {
		MeetingProposal proposal = proposal(Instant.now().plus(Duration.ofDays(2)), coordinator.getId());

		service.tellConfirmed(proposal);

		verify(notifications).create(eq(mentor), eq(NotificationCategory.MEETING_CHANGE),
				eq("Görüşme saati kesinleşti"), argThat(body -> body.startsWith("Ayşe Mentee ile")),
				eq("/student/appointments"));
		verify(notifications).create(eq(mentee), eq(NotificationCategory.MEETING_CHANGE),
				eq("Görüşme saati kesinleşti"), argThat(body -> body.startsWith("Mert Mentor ile")),
				eq("/student/appointments"));
		verify(notifications).create(eq(coordinator), eq(NotificationCategory.MEETING_CHANGE),
				eq("Görüşme saati kesinleşti"), argThat(body -> body.startsWith("Mert Mentor ve Ayşe Mentee")),
				eq("/coordinator/mentorships"));
	}

	@Test
	void aTimeAStudentSuggestedTellsNoCoordinatorAndAnErasedStudentHearsNothing() {
		MeetingProposal proposal = proposal(Instant.now().plus(Duration.ofDays(2)), mentee.getId());
		mentor.setStatus(UserAccountStatus.REJECTED);

		service.tellDeclined(proposal, mentee);
		service.tellConfirmed(proposal);

		verify(notifications, never()).create(eq(mentor), any(), anyString(), anyString(), anyString());
		verify(notifications, never()).create(eq(coordinator), any(), anyString(), anyString(), anyString());
		verify(users, never()).findById(any());
	}

	@Test
	void theOtherStudentAndTheCoordinatorHearATimeWasDeclined() {
		MeetingProposal proposal = proposal(Instant.now().plus(Duration.ofDays(2)), coordinator.getId());

		service.tellDeclined(proposal, mentor);

		verify(notifications).create(eq(mentee), eq(NotificationCategory.MEETING_CHANGE),
				eq("Görüşme önerisi reddedildi"), argThat(body -> body.startsWith("Mert Mentor,")),
				eq("/student/appointments"));
		verify(notifications).create(eq(coordinator), eq(NotificationCategory.MEETING_CHANGE),
				eq("Görüşme önerisi reddedildi"), anyString(), eq("/coordinator/mentorships"));
		verify(notifications, never()).create(eq(mentor), any(), anyString(), anyString(), anyString());
	}

	@Test
	void aStudentOutsideThePairOrARequestThatIsNotAPeerMatchFindsNothingAndLocksNothing() {
		AppUser outsider = user("Başka Biri");
		when(peerMentoring.requireStudent(outsider.getId())).thenReturn(outsider);
		when(requests.findPartiesById(request.getId())).thenAnswer(call -> Optional.of(partiesOf(request)));

		assertThatThrownBy(() -> service.suggest(outsider.getId(), request.getId(), UUID.randomUUID()))
				.isInstanceOf(ResourceNotFoundException.class);

		when(peerMentoring.requireStudent(mentee.getId())).thenReturn(mentee);
		request.setSupportArea("Pazarlama");
		assertThatThrownBy(() -> service.suggest(mentee.getId(), request.getId(), UUID.randomUUID()))
				.isInstanceOf(ResourceNotFoundException.class);
		verify(holds, never()).lockPair(any(), any());
	}

	@Test
	void theMentorSuggestsAnotherTimeAndTheMenteeIsAskedToConfirm() {
		when(peerMentoring.requireStudent(mentor.getId())).thenReturn(mentor);
		when(requests.findPartiesById(request.getId())).thenAnswer(call -> Optional.of(partiesOf(request)));
		when(requests.findForUpdate(request.getId())).thenReturn(Optional.of(request));
		MentorAvailabilitySlot free = slot(mentor, Instant.now().plus(Duration.ofDays(3)));

		service.suggest(mentor.getId(), request.getId(), free.getId());

		ArgumentCaptor<MeetingProposal> saved = ArgumentCaptor.forClass(MeetingProposal.class);
		verify(proposals).save(saved.capture());
		assertThat(saved.getValue().getMentorAcceptedAt()).isNotNull();
		assertThat(saved.getValue().getTeamAcceptedAt()).isNull();
		assertThat(saved.getValue().getProposedBy()).isEqualTo(mentor.getId());
		verify(notifications).create(eq(mentee), eq(NotificationCategory.MEETING_CHANGE),
				eq("Yeni görüşme saati önerisi"), argThat(body -> body.startsWith("Mert Mentor görüşmeniz için")),
				eq("/student/appointments"));
	}

	@Test
	void noNewTimeIsTakenForAMatchThatEndedOrAlreadyHasASession() {
		when(peerMentoring.requireStudent(mentee.getId())).thenReturn(mentee);
		when(requests.findPartiesById(request.getId())).thenAnswer(call -> Optional.of(partiesOf(request)));
		when(requests.findForUpdate(request.getId())).thenReturn(Optional.of(request));

		when(meetings.findNotCancelledByMentorshipRequestId(request.getId()))
				.thenReturn(List.of(sessionIn(Duration.ofDays(1))));
		assertThatThrownBy(() -> service.suggest(mentee.getId(), request.getId(), UUID.randomUUID()))
				.isInstanceOf(ConflictException.class);

		request.setStatus(MentorshipRequestStatus.CANCELLED);
		assertThatThrownBy(() -> service.suggest(mentee.getId(), request.getId(), UUID.randomUUID()))
				.isInstanceOf(ConflictException.class);

		when(requests.findForUpdate(request.getId())).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.suggest(mentee.getId(), request.getId(), UUID.randomUUID()))
				.isInstanceOf(ResourceNotFoundException.class);
		verify(proposals, never()).save(any());
	}

	private MeetingProposal proposal(Instant at, UUID proposedBy) {
		MeetingProposal proposal = new MeetingProposal();
		proposal.setId(UUID.randomUUID());
		proposal.setMentorshipRequest(request);
		proposal.setMentor(mentor);
		proposal.setProposedBy(proposedBy);
		proposal.setScheduledAt(at);
		proposal.setDurationMinutes(45);
		proposal.setStatus(MeetingProposalStatus.PENDING);
		return proposal;
	}

	private MentorAvailabilitySlot slot(AppUser owner, Instant startsAt) {
		MentorAvailabilitySlot slot = new MentorAvailabilitySlot();
		slot.setId(UUID.randomUUID());
		slot.setMentor(owner);
		slot.setStartsAt(startsAt);
		slot.setDurationMinutes(45);
		when(slots.findById(slot.getId())).thenReturn(Optional.of(slot));
		return slot;
	}

	/** The projection as the database would give it now, so a test may change the request first. */
	private static MentorshipRequestRepository.Parties partiesOf(MentorshipRequest request) {
		return new MentorshipRequestRepository.Parties() {
			@Override
			public UUID getMentorId() {
				return request.getMentor().getId();
			}

			@Override
			public UUID getRequesterId() {
				return request.getRequester().getId();
			}

			@Override
			public String getSupportArea() {
				return request.getSupportArea();
			}

			@Override
			public MentorshipRequestStatus getStatus() {
				return request.getStatus();
			}
		};
	}

	private static AppUser user(String name) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		user.setEmail(name.replace(' ', '.').toLowerCase(Locale.ROOT) + "@example.test");
		return user;
	}

	/** A session of the match starting this far from now (negative: in the past). */
	private Meeting sessionIn(Duration fromNow) {
		return Meeting.forMentorshipRequest(request, Instant.now().plus(fromNow), 45);
	}
}
