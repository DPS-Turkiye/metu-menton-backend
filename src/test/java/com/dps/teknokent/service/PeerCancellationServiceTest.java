package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;

import com.dps.teknokent.domain.MeetingProposalStatus;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.PeerSessionCancelCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;

class PeerCancellationServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-07T09:00:00Z");

	private final PeerMentoringService peerMentoring = mock(PeerMentoringService.class);
	private final MentorshipRequestRepository requests = mock(MentorshipRequestRepository.class);
	private final MeetingRepository meetings = mock(MeetingRepository.class);
	private final MentorSlotHolds holds = mock(MentorSlotHolds.class);
	private final NotificationService notifications = mock(NotificationService.class);
	private final MailService mail = mock(MailService.class);
	private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
	private final PeerMeetingProposalService proposals = mock(PeerMeetingProposalService.class);
	private final PeerCancellationService service = new PeerCancellationService(peerMentoring, requests, meetings,
			holds, notifications, mail, events, proposals, Clock.fixed(NOW, ZoneOffset.UTC));

	private AppUser mentee;
	private AppUser mentor;
	private AppUser outsider;
	private MentorshipRequest request;

	@BeforeEach
	void setUp() {
		mentee = user("Ayşe Mentee");
		mentor = user("Mert Mentor");
		outsider = user("Başka Biri");
		for (AppUser user : new AppUser[] { mentee, mentor, outsider }) {
			when(peerMentoring.requireStudent(user.getId())).thenReturn(user);
		}
		request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setRequester(mentee);
		request.setMentor(mentor);
		request.setSupportArea("CAREER_INTERNSHIP");
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		when(requests.findPartiesById(request.getId())).thenAnswer(call -> Optional.of(partiesOf(request)));
		when(requests.findForUpdate(request.getId())).thenReturn(Optional.of(request));
		when(requests.saveAndFlush(request)).thenReturn(request);
		when(mail.link(anyString())).thenAnswer(call -> "https://hocam.test" + call.getArgument(0));
	}

	@Test
	void theMenteeEndsTheMentoringAndEverySessionStillToComeIsCancelled() {
		Meeting held = session(NOW.minus(Duration.ofDays(2)), MeetingStatus.SCHEDULED);
		Meeting running = session(NOW.minus(Duration.ofMinutes(10)), MeetingStatus.SCHEDULED);
		Meeting next = session(NOW.plus(Duration.ofDays(1)), MeetingStatus.SCHEDULED);
		Meeting later = session(NOW.plus(Duration.ofDays(8)), MeetingStatus.SCHEDULED);
		Meeting alreadyCancelled = session(NOW.plus(Duration.ofDays(3)), MeetingStatus.CANCELLED);
		when(meetings.findAllByMentorshipRequestIdForUpdate(request.getId()))
				.thenReturn(List.of(held, running, next, later, alreadyCancelled));

		service.cancelMentoring(mentee.getId(), request.getId(), "  Staj buldum, artık gerek kalmadı.  ");

		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.CANCELLED);
		assertThat(request.getCancelledBy()).isSameAs(mentee);
		assertThat(request.getCancelledAt()).isEqualTo(NOW);
		assertThat(request.getCancelReason()).isEqualTo("Staj buldum, artık gerek kalmadı.");
		assertThat(next.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		assertThat(later.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		assertThat(held.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		assertThat(running.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		for (Meeting cancelled : List.of(next, later)) {
			assertThat(cancelled.getCancelledBy()).isSameAs(mentee);
			assertThat(cancelled.getCancelledAt()).isEqualTo(NOW);
			assertThat(cancelled.getCancelCategory()).isEqualTo(PeerSessionCancelCategory.MENTORING_ENDED);
			assertThat(cancelled.getCancelNote()).isNull();
			assertThat(cancelled.isCancelledLate()).isFalse();
		}
		assertThat(alreadyCancelled.getCancelCategory()).isNull();
		verify(meetings).saveAllAndFlush(List.of(next, later));
		verify(peerMentoring).toResponse(request);
		verify(notifications).create(eq(mentor), eq(NotificationCategory.MEETING_CHANGE),
				eq("Akran mentorluğu sonlandırıldı"),
				eq("Ayşe Mentee akran mentorluğunuzu sonlandırdı. Planlı 2 görüşme iptal edildi."
						+ " Sebep: Staj buldum, artık gerek kalmadı."),
				eq("/student/appointments"));
		verify(mail).sendOptionalAfterCommit(eq(mentor), eq(NotificationCategory.MEETING_CHANGE),
				eq("Akran mentorluğu sonlandırıldı"),
				argThat(body -> body.contains("Merhaba Mert Mentor")
						&& body.contains("Sebep: Staj buldum")
						&& body.contains("https://hocam.test/student/appointments")));
	}

	@Test
	void theMentorMayEndItTooWithoutAReason() {
		when(meetings.findAllByMentorshipRequestIdForUpdate(request.getId())).thenReturn(List.of());

		service.cancelMentoring(mentor.getId(), request.getId(), null);

		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.CANCELLED);
		assertThat(request.getCancelledBy()).isSameAs(mentor);
		assertThat(request.getCancelReason()).isNull();
		verify(notifications).create(eq(mentee), eq(NotificationCategory.MEETING_CHANGE),
				eq("Akran mentorluğu sonlandırıldı"), eq("Mert Mentor akran mentorluğunuzu sonlandırdı."),
				eq("/student/appointments"));
	}

	@Test
	void theMentorsRowIsLockedBeforeTheRequestIsRead() {
		when(meetings.findAllByMentorshipRequestIdForUpdate(request.getId())).thenReturn(List.of());

		service.cancelMentoring(mentee.getId(), request.getId(), "");

		InOrder order = inOrder(holds, requests, meetings);
		order.verify(holds).lock(mentor.getId());
		order.verify(requests).findForUpdate(request.getId());
		order.verify(meetings).findAllByMentorshipRequestIdForUpdate(request.getId());
	}

	@Test
	void onlyAnOngoingMentoringCanBeEnded() {
		for (MentorshipRequestStatus status : List.of(MentorshipRequestStatus.PENDING,
				MentorshipRequestStatus.DECLINED, MentorshipRequestStatus.WITHDRAWN,
				MentorshipRequestStatus.CANCELLED)) {
			request.setStatus(status);
			assertThatThrownBy(() -> service.cancelMentoring(mentee.getId(), request.getId(), null))
					.isInstanceOf(InvalidRequestException.class);
		}
		verify(notifications, never()).create(any(), any(), anyString(), anyString(), anyString());
	}

	@Test
	void someoneOutsideThePairOrANonPeerRequestFindsNothing() {
		assertThatThrownBy(() -> service.cancelMentoring(outsider.getId(), request.getId(), null))
				.isInstanceOf(ResourceNotFoundException.class);
		request.setSupportArea("Startup büyüme stratejisi");
		assertThatThrownBy(() -> service.cancelMentoring(mentee.getId(), request.getId(), null))
				.isInstanceOf(ResourceNotFoundException.class);
		UUID missing = UUID.randomUUID();
		when(requests.findPartiesById(missing)).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.cancelMentoring(mentee.getId(), missing, null))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		// Nobody outside the pair gets to hold the mentor's row, even for a moment.
		verify(holds, never()).lock(any());
	}

	@Test
	void anErasedStudentIsToldNothing() {
		mentor.setStatus(UserAccountStatus.DELETED);
		when(meetings.findAllByMentorshipRequestIdForUpdate(request.getId())).thenReturn(List.of());

		service.cancelMentoring(mentee.getId(), request.getId(), null);

		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.CANCELLED);
		verify(notifications, never()).create(any(), any(), anyString(), anyString(), anyString());
		verify(mail, never()).sendOptionalAfterCommit(any(), any(), anyString(), anyString());
	}

	@Test
	void aReasonCannotLayOutLinesOfItsOwnInTheMail() {
		when(meetings.findAllByMentorshipRequestIdForUpdate(request.getId())).thenReturn(List.of());

		service.cancelMentoring(mentee.getId(), request.getId(), "Teşekkürler\n\n\nGiriş: kötü.örnek  ");

		assertThat(request.getCancelReason()).isEqualTo("Teşekkürler Giriş: kötü.örnek");
	}

	@Test
	void endingTheMentoringSendsOutABotAlreadyWaitingForTheNextSession() {
		Meeting soon = session(NOW.plus(Duration.ofMinutes(3)), MeetingStatus.SCHEDULED);
		withBotInRoom(soon);
		when(meetings.findAllByMentorshipRequestIdForUpdate(request.getId())).thenReturn(List.of(soon));

		service.cancelMentoring(mentor.getId(), request.getId(), null);

		assertThat(soon.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		// Ending the mentoring is an act of its own, not a late cancel of the session about to start.
		assertThat(soon.isCancelledLate()).isFalse();
		verify(events).publishEvent(new PeerBotRecall.Recalled(soon.getId(), soon.getMeetLink(), false));
	}

	@Test
	void eitherOfThePairCancelsOneUpcomingSessionAndTheMentoringGoesOn() {
		Meeting next = session(Instant.parse("2026-12-12T11:00:00Z"), MeetingStatus.SCHEDULED);
		when(meetings.findForUpdate(next.getId())).thenReturn(Optional.of(next));

		service.cancelSession(mentor.getId(), next.getId(), PeerSessionCancelCategory.EXAM_OR_CLASS,
				" Sınavım\nçıktı ");

		assertThat(next.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		assertThat(next.getCancelledBy()).isSameAs(mentor);
		assertThat(next.getCancelledAt()).isEqualTo(NOW);
		assertThat(next.getCancelCategory()).isEqualTo(PeerSessionCancelCategory.EXAM_OR_CLASS);
		assertThat(next.getCancelNote()).isEqualTo("Sınavım çıktı");
		assertThat(next.isCancelledLate()).isFalse();
		verify(meetings).saveAndFlush(next);
		verify(notifications).create(eq(mentee), eq(NotificationCategory.MEETING_CHANGE),
				eq("Akran görüşmesi iptal edildi"),
				eq("Mert Mentor, 12 Aralık Cumartesi · 14:00 görüşmenizi iptal etti. Sebep: Sınav / ders"),
				eq("/student/appointments"));
		verify(mail).sendOptionalAfterCommit(eq(mentee), eq(NotificationCategory.MEETING_CHANGE),
				eq("Akran görüşmesi iptal edildi"), anyString());
	}

	@Test
	void aCancelLessThanADayBeforeTheStartIsRecordedAsLate() {
		Meeting tomorrowJustInside = session(NOW.plus(Duration.ofHours(24)).minusSeconds(1), MeetingStatus.SCHEDULED);
		Meeting aFullDayAhead = session(NOW.plus(Duration.ofHours(24)), MeetingStatus.SCHEDULED);
		for (Meeting meeting : List.of(tomorrowJustInside, aFullDayAhead)) {
			when(meetings.findForUpdate(meeting.getId())).thenReturn(Optional.of(meeting));
			service.cancelSession(mentee.getId(), meeting.getId(), PeerSessionCancelCategory.PERSONAL, null);
		}

		assertThat(tomorrowJustInside.isCancelledLate()).isTrue();
		assertThat(aFullDayAhead.isCancelledLate()).isFalse();
	}

	@Test
	void mentoringEndedIsNotAReasonAStudentCanPick() {
		Meeting next = session(NOW.plus(Duration.ofDays(1)), MeetingStatus.SCHEDULED);

		assertThatThrownBy(() -> service.cancelSession(mentee.getId(), next.getId(),
				PeerSessionCancelCategory.MENTORING_ENDED, null))
				.isInstanceOf(InvalidRequestException.class);
		assertThat(next.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		verify(meetings, never()).findForUpdate(any());
	}

	@Test
	void aSecondCancelOfTheSameSessionIsRefusedAndTheFirstRecordStays() {
		Meeting next = session(NOW.plus(Duration.ofDays(2)), MeetingStatus.SCHEDULED);
		when(meetings.findForUpdate(next.getId())).thenReturn(Optional.of(next));

		service.cancelSession(mentee.getId(), next.getId(), PeerSessionCancelCategory.PERSONAL, "ilk");
		// The double click, or the mentor cancelling at the same moment, reads the row after the first commit.
		assertThatThrownBy(() -> service.cancelSession(mentor.getId(), next.getId(),
				PeerSessionCancelCategory.OTHER, "ikinci"))
				.isInstanceOf(InvalidRequestException.class);

		assertThat(next.getCancelledBy()).isSameAs(mentee);
		assertThat(next.getCancelCategory()).isEqualTo(PeerSessionCancelCategory.PERSONAL);
		assertThat(next.getCancelNote()).isEqualTo("ilk");
		verify(meetings, times(1)).saveAndFlush(next);
		verify(notifications, times(1)).create(any(), any(), anyString(), anyString(), anyString());
	}

	@Test
	void aSessionThatHasStartedEndedOrWasCancelledCannotBeCancelled() {
		Meeting started = session(NOW.minus(Duration.ofMinutes(5)), MeetingStatus.SCHEDULED);
		Meeting done = session(NOW.plus(Duration.ofDays(1)), MeetingStatus.COMPLETED);
		Meeting cancelled = session(NOW.plus(Duration.ofDays(1)), MeetingStatus.CANCELLED);
		for (Meeting meeting : List.of(started, done, cancelled)) {
			when(meetings.findForUpdate(meeting.getId())).thenReturn(Optional.of(meeting));
			MeetingStatus before = meeting.getStatus();
			assertThatThrownBy(() -> service.cancelSession(mentee.getId(), meeting.getId(),
					PeerSessionCancelCategory.PERSONAL, null))
					.isInstanceOf(InvalidRequestException.class);
			assertThat(meeting.getStatus()).isEqualTo(before);
		}
	}

	@Test
	void anotherPersonsOrANonPeerSessionIsNotFoundAndNothingIsLocked() {
		Meeting next = session(NOW.plus(Duration.ofDays(1)), MeetingStatus.SCHEDULED);
		assertThatThrownBy(
				() -> service.cancelSession(outsider.getId(), next.getId(), PeerSessionCancelCategory.PERSONAL, null))
				.isInstanceOf(ResourceNotFoundException.class);

		Meeting teamMeeting = session(NOW.plus(Duration.ofDays(1)), MeetingStatus.SCHEDULED);
		teamMeeting.setMentorshipRequest(null);
		assertThatThrownBy(() -> service.cancelSession(mentee.getId(), teamMeeting.getId(),
				PeerSessionCancelCategory.PERSONAL, null))
				.isInstanceOf(ResourceNotFoundException.class);

		UUID missing = UUID.randomUUID();
		assertThatThrownBy(
				() -> service.cancelSession(mentee.getId(), missing, PeerSessionCancelCategory.PERSONAL, null))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThat(next.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		verify(meetings, never()).findForUpdate(any());
	}

	@Test
	void theConsentsOfACancelledSessionLapseSoNothingCouldRecordIt() {
		Meeting next = session(NOW.plus(Duration.ofDays(1)), MeetingStatus.SCHEDULED);
		next.setRecordConsentMentorAt(NOW.minus(Duration.ofHours(2)));
		next.setRecordConsentMenteeAt(NOW.minus(Duration.ofHours(1)));
		next.setTranscribeRequested(true);
		when(meetings.findForUpdate(next.getId())).thenReturn(Optional.of(next));

		service.cancelSession(mentee.getId(), next.getId(), PeerSessionCancelCategory.PERSONAL, null);

		assertThat(next.getRecordConsentMentorAt()).isNull();
		assertThat(next.getRecordConsentMenteeAt()).isNull();
		assertThat(next.isTranscribeRequested()).isFalse();
	}

	@Test
	void theNoteIsKeptForStaffAndNeverReachesTheOtherStudent() {
		Meeting next = session(NOW.plus(Duration.ofDays(1)), MeetingStatus.SCHEDULED);
		when(meetings.findForUpdate(next.getId())).thenReturn(Optional.of(next));
		String note = "ç".repeat(499) + "Z";

		service.cancelSession(mentee.getId(), next.getId(), PeerSessionCancelCategory.OTHER, note);

		assertThat(next.getCancelNote()).isEqualTo(note);
		ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
		verify(notifications).create(eq(mentor), eq(NotificationCategory.MEETING_CHANGE), anyString(), body.capture(),
				eq("/student/appointments"));
		assertThat(body.getValue()).endsWith("Sebep: Diğer").doesNotContain("çç");
		ArgumentCaptor<String> mailBody = ArgumentCaptor.forClass(String.class);
		verify(mail).sendOptionalAfterCommit(eq(mentor), eq(NotificationCategory.MEETING_CHANGE), anyString(),
				mailBody.capture());
		assertThat(mailBody.getValue()).contains("Sebep: Diğer").doesNotContain("ççç");
	}

	@Test
	void aBotAlreadyWaitingInTheRoomIsSentOutAndKeepsNothing() {
		Meeting soon = session(NOW.plus(Duration.ofMinutes(3)), MeetingStatus.SCHEDULED);
		withBotInRoom(soon);
		when(meetings.findForUpdate(soon.getId())).thenReturn(Optional.of(soon));

		service.cancelSession(mentee.getId(), soon.getId(), PeerSessionCancelCategory.PERSONAL, null);

		assertThat(soon.getRecordingStoppedAt()).isNotNull();
		assertThat(soon.getRecordingDeletedAt()).isNotNull();
		verify(events).publishEvent(new PeerBotRecall.Recalled(soon.getId(), soon.getMeetLink(), false));
	}

	@Test
	void theCoordinatorEndsAMatchAndBothStudentsHearWhileItsPendingTimeIsWithdrawn() {
		AppUser coordinator = user("Koordinatör Kişi");
		Meeting next = session(NOW.plus(Duration.ofDays(1)), MeetingStatus.SCHEDULED);
		when(meetings.findAllByMentorshipRequestIdForUpdate(request.getId())).thenReturn(List.of(next));

		service.endAsCoordinator(coordinator, request.getId(), "Yanlış eşleşme");

		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.CANCELLED);
		assertThat(request.getCancelledBy()).isSameAs(coordinator);
		assertThat(next.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		assertThat(next.getCancelCategory()).isEqualTo(PeerSessionCancelCategory.MENTORING_ENDED);
		verify(proposals).closePending(request.getId(), MeetingProposalStatus.WITHDRAWN);
		verify(notifications).create(eq(mentee), eq(NotificationCategory.MEETING_CHANGE),
				eq("Akran mentorluğu koordinatör tarafından sonlandırıldı"),
				argThat(body -> body.startsWith("Koordinatörün Mert Mentor ile akran mentorluğunuzu sonlandırdı.")
						&& body.contains("Sebep: Yanlış eşleşme")),
				eq("/student/appointments"));
		verify(notifications).create(eq(mentor), eq(NotificationCategory.MEETING_CHANGE),
				eq("Akran mentorluğu koordinatör tarafından sonlandırıldı"),
				argThat(body -> body.startsWith("Koordinatörün Ayşe Mentee ile")), eq("/student/appointments"));
		verify(mail, times(2)).sendOptionalAfterCommit(any(), eq(NotificationCategory.MEETING_CHANGE),
				eq("Akran mentorluğu koordinatör tarafından sonlandırıldı"),
				anyString());
	}

	@Test
	void theCoordinatorCannotEndARequestThatIsNotAPeerMatch() {
		AppUser coordinator = user("Koordinatör Kişi");
		request.setSupportArea("Pazarlama");

		assertThatThrownBy(() -> service.endAsCoordinator(coordinator, request.getId(), null))
				.isInstanceOf(ResourceNotFoundException.class);
		verify(holds, never()).lock(any());
		verify(proposals, never()).closePending(any(), any());
	}

	private static void withBotInRoom(Meeting meeting) {
		meeting.setRecordConsentMentorAt(NOW.minus(Duration.ofDays(1)));
		meeting.setRecordConsentMenteeAt(NOW.minus(Duration.ofDays(1)));
		meeting.setTranscribeRequested(true);
		meeting.setBotDispatchedAt(NOW.minus(Duration.ofMinutes(1)));
		meeting.setMeetLink("https://meet.google.com/abc-defg-hij");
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

	private Meeting session(Instant startsAt, MeetingStatus status) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMentorshipRequest(request);
		meeting.setScheduledAt(startsAt);
		meeting.setDurationMinutes(45);
		meeting.setStatus(status);
		when(meetings.findPartiesByMeetingId(meeting.getId()))
				.thenAnswer(call -> Optional.ofNullable(meeting.getMentorshipRequest()).map(found -> partiesOf(found)));
		return meeting;
	}

	private static AppUser user(String name) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		user.setEmail(name.replace(' ', '.').toLowerCase(java.util.Locale.ROOT) + "@example.test");
		return user;
	}
}
