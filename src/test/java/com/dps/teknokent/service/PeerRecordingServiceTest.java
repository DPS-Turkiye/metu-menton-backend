package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.dto.responses.AppointmentResponse;
import com.dps.teknokent.dto.responses.MeetingAssistantShareResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingAssistantShare;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MeetingRepository;

class PeerRecordingServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-07T09:00:00Z");
	private static final MeetingProviderStatus PROVIDER = new MeetingProviderStatus("https://vexa.test", "key");

	private final PeerMentoringService peerMentoring = mock(PeerMentoringService.class);
	private final DomainLookupService lookup = mock(DomainLookupService.class);
	private final MeetingRepository meetings = mock(MeetingRepository.class);
	private final TranscriptBotCapacityService capacity = mock(TranscriptBotCapacityService.class);
	private final MeetingAssistantShareService shares = mock(MeetingAssistantShareService.class);
	private final AssistantService assistant = mock(AssistantService.class);

	private AppUser student;
	private AppUser mentor;
	private AppUser outsider;
	private MentorshipRequest request;
	private Meeting session;

	@BeforeEach
	void setUp() {
		student = user();
		mentor = user();
		outsider = user();
		for (AppUser user : new AppUser[] { student, mentor, outsider }) {
			when(peerMentoring.requireStudent(user.getId())).thenReturn(user);
		}
		request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setRequester(student);
		request.setMentor(mentor);
		request.setSupportArea("CAREER_INTERNSHIP");
		request.setMeetingMode(MeetingMode.ONLINE);
		session = new Meeting();
		session.setId(UUID.randomUUID());
		session.setMentorshipRequest(request);
		session.setScheduledAt(NOW.plus(Duration.ofDays(1)));
		session.setDurationMinutes(45);
		session.setStatus(MeetingStatus.SCHEDULED);
		session.setMeetLink("https://meet.google.com/abc-defg-hij");
		when(lookup.requireMeeting(session.getId())).thenReturn(session);
	}

	@Test
	void theBotIsSentOnlyOnceBothPeopleAgree() {
		PeerRecordingService service = service(true);

		AppointmentResponse.Recording mine = service.setConsent(student.getId(), session.getId(), true);
		assertThat(mine).isEqualTo(
				new AppointmentResponse.Recording(true, true, false, true, false, false, false, false, false, false,
						false, false, false, false, false));
		assertThat(session.isTranscribeRequested()).isFalse();
		verify(capacity, never()).requireSlot(session);

		AppointmentResponse.Recording both = service.setConsent(mentor.getId(), session.getId(), true);
		assertThat(both).isEqualTo(
				new AppointmentResponse.Recording(true, true, false, true, true, false, false, false, false, false,
						false, false, false, false, false));
		assertThat(session.isTranscribeRequested()).isTrue();
		assertThat(session.getRecordConsentMentorAt()).isEqualTo(NOW);
		verify(capacity).requireSlot(session);
	}

	@Test
	void eitherOneTakingItBackTurnsTheBotOff() {
		PeerRecordingService service = service(true);
		service.setConsent(student.getId(), session.getId(), true);
		service.setConsent(mentor.getId(), session.getId(), true);

		AppointmentResponse.Recording after = service.setConsent(student.getId(), session.getId(), false);

		assertThat(after.mine()).isFalse();
		assertThat(after.theirs()).isTrue();
		assertThat(session.getRecordConsentMenteeAt()).isNull();
		assertThat(session.isTranscribeRequested()).isFalse();
	}

	@Test
	void aFullHourOfBotsRefusesTheSecondConsent() {
		PeerRecordingService service = service(true);
		service.setConsent(student.getId(), session.getId(), true);
		doThrow(new ConflictException("full")).when(capacity).requireSlot(session);

		assertThatThrownBy(() -> service.setConsent(mentor.getId(), session.getId(), true))
				.isInstanceOf(ConflictException.class);
		// Only the first consent was saved; the refused one rolls back with its transaction.
		verify(meetings, times(1)).save(session);
	}

	@Test
	void nothingCanBeGivenWhileRecordingIsOff() {
		assertThatThrownBy(() -> service(false).setConsent(student.getId(), session.getId(), true))
				.isInstanceOf(ConflictException.class);
		assertThat(session.getRecordConsentMenteeAt()).isNull();
	}

	@Test
	void consentIsFixedOnceTheSessionStartsTheBotJoinsOrItIsFaceToFaceOrCancelled() {
		PeerRecordingService service = service(true);
		session.setScheduledAt(NOW.minus(Duration.ofMinutes(1)));
		assertClosed(service);
		session.setScheduledAt(NOW.plus(Duration.ofDays(1)));
		session.setBotDispatchedAt(NOW);
		assertClosed(service);
		session.setBotDispatchedAt(null);
		session.setPlace("Kütüphane");
		assertClosed(service);
		session.setPlace(null);
		request.setMeetingMode(MeetingMode.IN_PERSON);
		assertClosed(service);
		request.setMeetingMode(MeetingMode.ONLINE);
		session.setStatus(MeetingStatus.CANCELLED);
		assertClosed(service);
	}

	@Test
	void onlyTheSessionsTwoPeopleMayTouchIt() {
		PeerRecordingService service = service(true);
		assertThatThrownBy(() -> service.setConsent(outsider.getId(), session.getId(), true))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> service.recording(outsider.getId(), session.getId()))
				.isInstanceOf(ResourceNotFoundException.class);
		request.setSupportArea("Fintech");
		assertThatThrownBy(() -> service.recording(student.getId(), session.getId()))
				.isInstanceOf(ResourceNotFoundException.class);
		verifyNoInteractions(shares);
	}

	@Test
	void eitherPersonReadsTheStoredTranscriptAndReport() {
		MeetingAssistantShareResponse stored = MeetingAssistantShareResponse.empty(session.getId());
		when(shares.find(session.getId(), null, mentor.getId())).thenReturn(stored);

		assertThat(service(false).recording(mentor.getId(), session.getId())).isSameAs(stored);
	}

	@Test
	void theStateIsHiddenWhereNothingCanBeRecordedOrRead() {
		assertThat(service(false).state(session, request, false, null)).isNull();
		session.setPlace("Kütüphane");
		assertThat(service(true).state(session, request, false, null)).isNull();
	}

	@Test
	void aStoredRecordingStaysReadableAfterRecordingIsSwitchedOff() {
		// A week ago, on a Monday inside the bot's hours.
		session.setScheduledAt(NOW.minus(Duration.ofDays(7)));
		session.setStatus(MeetingStatus.COMPLETED);
		session.setRecordConsentMentorAt(NOW.minus(Duration.ofDays(8)));
		session.setRecordConsentMenteeAt(NOW.minus(Duration.ofDays(8)));
		MeetingAssistantShare share = MeetingAssistantShare.emptyFor(session);
		share.setTranscript("[]");

		AppointmentResponse.Recording state = service(false).state(session, request, true, share);

		assertThat(state).isEqualTo(
				new AppointmentResponse.Recording(false, true, false, true, true, true, false, false, false, false,
						false, false, false, false, false));
	}

	@Test
	void theTwoPeopleConsentInTurnUnderARowLock() {
		service(true).setConsent(student.getId(), session.getId(), true);

		InOrder order = inOrder(meetings, lookup);
		order.verify(meetings).findForUpdate(session.getId());
		order.verify(lookup).requireMeeting(session.getId());
	}

	@Test
	void aSessionOutsideTheBotsHoursCannotBeAgreedToButConsentCanStillBeTakenBack() {
		PeerRecordingService service = service(true);
		service.setConsent(student.getId(), session.getId(), true);
		// Tuesday 20:30 Istanbul for 45 minutes ends after 21:00.
		session.setScheduledAt(Instant.parse("2026-12-08T17:30:00Z"));

		assertThatThrownBy(() -> service.setConsent(mentor.getId(), session.getId(), true))
				.isInstanceOf(ConflictException.class);
		AppointmentResponse.Recording after = service.setConsent(student.getId(), session.getId(), false);

		assertThat(after.withinHours()).isFalse();
		assertThat(after.mine()).isFalse();
		assertThat(session.isTranscribeRequested()).isFalse();
	}

	@Test
	void anAgreedSessionThatEndedWithoutATranscriptSaysTheBotMissedIt() {
		session.setRecordConsentMentorAt(NOW.minus(Duration.ofDays(2)));
		session.setRecordConsentMenteeAt(NOW.minus(Duration.ofDays(2)));
		session.setTranscribeRequested(true);
		session.setStatus(MeetingStatus.COMPLETED);
		// Ended at 08:45, 15 minutes ago: not yet missed.
		session.setScheduledAt(NOW.minus(Duration.ofMinutes(60)));
		AppointmentResponse.Recording waiting = service(true).state(session, request, true, null);
		assertThat(waiting).isNotNull();
		assertThat(waiting.missed()).isFalse();

		session.setScheduledAt(NOW.minus(Duration.ofMinutes(90)));
		AppointmentResponse.Recording missed = service(true).state(session, request, true, null);
		assertThat(missed).isNotNull();
		assertThat(missed.missed()).isTrue();

		session.setStatus(MeetingStatus.CANCELLED);
		AppointmentResponse.Recording cancelled = service(true).state(session, request, true, null);
		assertThat(cancelled).isNotNull();
		assertThat(cancelled.missed()).isFalse();
		session.setStatus(MeetingStatus.COMPLETED);

		MeetingAssistantShare share = MeetingAssistantShare.emptyFor(session);
		share.setTranscript("[]");
		AppointmentResponse.Recording recorded = service(true).state(session, request, true, share);
		assertThat(recorded).isNotNull();
		assertThat(recorded.missed()).isFalse();
	}

	@Test
	void aTranscriptStillBeingAskedForOrGivenUpOnSaysSoInsteadOfMissed() {
		session.setRecordConsentMentorAt(NOW.minus(Duration.ofDays(1)));
		session.setRecordConsentMenteeAt(NOW.minus(Duration.ofDays(1)));
		session.setStatus(MeetingStatus.COMPLETED);
		session.setScheduledAt(NOW.minus(Duration.ofHours(3)));
		session.setTranscriptRetryAt(NOW.plus(Duration.ofMinutes(8)));

		AppointmentResponse.Recording retrying = service(true).state(session, request, true, null);
		assertThat(retrying).isNotNull();
		assertThat(retrying.transcriptRetrying()).isTrue();
		assertThat(retrying.transcriptFailed()).isFalse();
		assertThat(retrying.missed()).isFalse();

		session.setTranscriptRetryAt(null);
		session.setTranscriptFailedAt(NOW.minus(Duration.ofMinutes(5)));
		AppointmentResponse.Recording failed = service(true).state(session, request, true, null);
		assertThat(failed).isNotNull();
		assertThat(failed.transcriptFailed()).isTrue();
		assertThat(failed.transcriptRetrying()).isFalse();
		assertThat(failed.missed()).isFalse();

		// A transcript that came after all wins over an old failure.
		MeetingAssistantShare share = MeetingAssistantShare.emptyFor(session);
		share.setTranscript("[]");
		AppointmentResponse.Recording recorded = service(true).state(session, request, true, share);
		assertThat(recorded).isNotNull();
		assertThat(recorded.transcriptFailed()).isFalse();
	}

	@Test
	void whileRecordingIsOffAConsentGivenEarlierCanStillBeTakenBack() {
		session.setRecordConsentMenteeAt(NOW.minus(Duration.ofDays(1)));
		PeerRecordingService off = service(false);

		AppointmentResponse.Recording before = off.state(session, request, false, null);
		assertThat(before).isNotNull();
		assertThat(before.changeable()).isTrue();
		AppointmentResponse.Recording after = off.setConsent(student.getId(), session.getId(), false);

		assertThat(after.mine()).isFalse();
		assertThat(after.changeable()).isFalse();
		assertThat(session.getRecordConsentMenteeAt()).isNull();
	}

	@Test
	void aSessionWhoseMeetRoomAnotherMeetingNearItUsesCannotBeAgreedTo() {
		Meeting neighbour = new Meeting();
		neighbour.setId(UUID.randomUUID());
		neighbour.setMeetLink(session.getMeetLink());
		neighbour.setScheduledAt(session.getScheduledAt().plus(Duration.ofMinutes(45)));
		neighbour.setDurationMinutes(30);
		neighbour.setStatus(MeetingStatus.SCHEDULED);
		when(meetings.findByMeetLinkContainingIgnoreCaseAndStatusNotAndScheduledAtBetween(
				eq("abc-defg-hij"), any(), any(), any())).thenReturn(List.of(session, neighbour));
		PeerRecordingService service = service(true);

		assertThatThrownBy(() -> service.setConsent(student.getId(), session.getId(), true))
				.isInstanceOf(ConflictException.class);
		AppointmentResponse.Recording state = service.state(session, request, false, null);
		assertThat(state).isNotNull();
		assertThat(state.sharedRoom()).isTrue();
	}

	@Test
	void afterTheRetentionPeriodASessionSaysItsRecordingWasDeletedNotMissed() {
		session.setRecordConsentMentorAt(NOW.minus(Duration.ofDays(100)));
		session.setRecordConsentMenteeAt(NOW.minus(Duration.ofDays(100)));
		session.setStatus(MeetingStatus.COMPLETED);
		session.setScheduledAt(NOW.minus(Duration.ofDays(91)));

		AppointmentResponse.Recording state = service(true).state(session, request, true, null);

		assertThat(state).isNotNull();
		assertThat(state.expired()).isTrue();
		assertThat(state.missed()).isFalse();
	}

	@Test
	void eitherPersonStopsTheBotDuringTheSessionAndTakingConsentBackDoesTooAndTheOtherSeesIt() {
		botInTheRoom();
		PeerRecordingService service = service(true);

		AppointmentResponse.Recording stopped = service.stop(student.getId(), session.getId());

		assertThat(stopped.stopped()).isTrue();
		assertThat(stopped.stoppable()).isFalse();
		assertThat(session.getRecordingStoppedAt()).isEqualTo(NOW);
		verify(assistant).stopBot("google_meet", "abc-defg-hij");
		AppointmentResponse.Recording theirs = service.state(session, request, true, null);
		assertThat(theirs).isNotNull();
		assertThat(theirs.stopped()).isTrue();
		// Both consents stay, so what the bot heard until the stop is kept.
		assertThat(RecordingConsentGate.bothAgreed(session)).isTrue();

		session.setRecordingStoppedAt(null);
		AppointmentResponse.Recording withdrawn = service.setConsent(mentor.getId(), session.getId(), false);
		assertThat(withdrawn.stopped()).isTrue();
	}

	@Test
	void stoppingABotThatIsNotInTheRoomIsRefused() {
		assertThatThrownBy(() -> service(true).stop(student.getId(), session.getId()))
				.isInstanceOf(ConflictException.class);
		verifyNoInteractions(assistant);
	}

	@Test
	void eitherPersonDeletesTheRecordingAndNeitherCanReadItAfterwards() {
		botInTheRoom();
		session.setStatus(MeetingStatus.COMPLETED);
		PeerRecordingService service = service(true);

		AppointmentResponse.Recording deleted = service.delete(mentor.getId(), session.getId());

		assertThat(deleted.deleted()).isTrue();
		assertThat(deleted.deletable()).isFalse();
		assertThat(session.getRecordingDeletedAt()).isEqualTo(NOW);
		verify(shares).deleteStored(session.getId());
		verify(assistant, never()).stopBot(any(), any());
		assertThat(service.recording(student.getId(), session.getId()).transcript()).isNull();
		verify(shares, never()).find(any(), any(), any());
		MeetingAssistantShare share = MeetingAssistantShare.emptyFor(session);
		share.setTranscript("[]");
		AppointmentResponse.Recording theirs = service.state(session, request, false, share);
		assertThat(theirs).isNotNull();
		assertThat(theirs.deleted()).isTrue();
		assertThat(theirs.transcriptReady()).isFalse();
		assertThat(theirs.missed()).isFalse();
	}

	@Test
	void deletingDuringTheSessionAlsoSendsTheBotOut() {
		botInTheRoom();

		service(true).delete(student.getId(), session.getId());

		assertThat(session.getRecordingStoppedAt()).isEqualTo(NOW);
		verify(assistant).stopBot("google_meet", "abc-defg-hij");
		verify(shares).deleteStored(session.getId());
	}

	@Test
	void onlyARecordedSessionCanBeDeletedAndOnlyByItsTwoPeople() {
		assertThatThrownBy(() -> service(true).delete(student.getId(), session.getId()))
				.isInstanceOf(ConflictException.class);
		botInTheRoom();
		assertThatThrownBy(() -> service(true).delete(outsider.getId(), session.getId()))
				.isInstanceOf(ResourceNotFoundException.class);
		verifyNoInteractions(shares);
	}

	private void botInTheRoom() {
		session.setScheduledAt(NOW.minus(Duration.ofMinutes(10)));
		session.setRecordConsentMentorAt(NOW.minus(Duration.ofDays(1)));
		session.setRecordConsentMenteeAt(NOW.minus(Duration.ofDays(1)));
		session.setTranscribeRequested(true);
		session.setBotDispatchedAt(NOW.minus(Duration.ofMinutes(12)));
	}

	private void assertClosed(PeerRecordingService service) {
		assertThatThrownBy(() -> service.setConsent(student.getId(), session.getId(), true))
				.isInstanceOf(ConflictException.class);
	}

	private PeerRecordingService service(boolean on) {
		PeerRecordingSettings settings = new PeerRecordingSettings(on ? "true" : "", "true", PROVIDER, "", "", "");
		return new PeerRecordingService(peerMentoring, lookup, meetings, capacity, shares, settings,
				TestRecordingGates.odtu(meetings, settings), assistant, Clock.fixed(NOW, ZoneOffset.UTC));
	}

	private static AppUser user() {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		return user;
	}
}
