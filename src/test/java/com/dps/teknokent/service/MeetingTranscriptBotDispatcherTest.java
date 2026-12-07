package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.dto.requests.AddBotRequest;
import com.dps.teknokent.dto.responses.AddBotResponse;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

@ExtendWith(MockitoExtension.class)
class MeetingTranscriptBotDispatcherTest {

	@Mock
	private MeetingRepository meetingRepository;
	@Mock
	private AssistantService assistantService;

	private MeetingTranscriptBotDispatcher dispatcher;

	@BeforeEach
	void setUp() {
		dispatcher = dispatcherFor("TEKNOKENT");
		// Every row is still planned when the guarded update runs, unless a test says otherwise.
		lenient().when(meetingRepository.markBotDispatched(any(), any()))
				.thenAnswer(call -> call.<Collection<?>>getArgument(0).size());
	}

	private MeetingTranscriptBotDispatcher dispatcherFor(String edition) {
		return new MeetingTranscriptBotDispatcher(meetingRepository, assistantService,
				new RecordingConsentGate(new EditionService(edition), meetingRepository,
						TestRecordingGates.RECORDING_ON));
	}

	@Test
	void atOdtuTheBotGoesOnlyToASessionBothPeopleAgreedToRecord() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting agreed = meeting("https://meet.google.com/aaa-bbbb-ccc");
		agreed.setRecordConsentMentorAt(now.minusSeconds(3600));
		agreed.setRecordConsentMenteeAt(now.minusSeconds(3600));
		Meeting copy = meeting("https://meet.google.com/aaa-bbbb-ccc");
		Meeting onlyFlagged = meeting("https://meet.google.com/ddd-eeee-fff");
		onlyFlagged.setRecordConsentMentorAt(now.minusSeconds(3600));
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(agreed, copy, onlyFlagged));
		when(assistantService.addBot(any())).thenReturn(
				new AddBotResponse("bot-1", "google_meet", "aaa-bbbb-ccc", "joining", "Mentor Bot"));

		int sent = dispatcherFor("ODTU").dispatchDueMeetings(now);

		assertThat(sent).isEqualTo(1);
		ArgumentCaptor<AddBotRequest> captor = ArgumentCaptor.forClass(AddBotRequest.class);
		verify(assistantService).addBot(captor.capture());
		assertThat(captor.getValue().meetingUrl()).isEqualTo("https://meet.google.com/aaa-bbbb-ccc");
		verify(meetingRepository).markBotDispatched(List.of(agreed.getId()), now);
	}

	@Test
	void atOdtuAnAgreedSessionMovedOutsideTheBotsHoursGetsNoBot() {
		// Saturday 5 Sep 2026, 15:00 Istanbul.
		Instant now = Instant.parse("2026-09-05T12:00:00Z");
		Meeting moved = meeting("https://meet.google.com/aaa-bbbb-ccc");
		moved.setScheduledAt(now);
		moved.setRecordConsentMentorAt(now.minusSeconds(86400));
		moved.setRecordConsentMenteeAt(now.minusSeconds(86400));
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(moved));

		assertThat(dispatcherFor("ODTU").dispatchDueMeetings(now)).isZero();

		verify(assistantService, never()).addBot(any());
		verify(meetingRepository, never()).markBotDispatched(any(), any());
	}

	@Test
	void atOdtuNoBotGoesAnywhereWhileRecordingIsSwitchedOff() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting agreed = meeting("https://meet.google.com/aaa-bbbb-ccc");
		agreed.setRecordConsentMentorAt(now.minusSeconds(3600));
		agreed.setRecordConsentMenteeAt(now.minusSeconds(3600));
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(agreed));
		PeerRecordingSettings off = new PeerRecordingSettings("false", "true",
				new MeetingProviderStatus("https://vexa.test", "key"), "", "", "");

		int sent = new MeetingTranscriptBotDispatcher(meetingRepository, assistantService,
				TestRecordingGates.odtu(meetingRepository, off)).dispatchDueMeetings(now);

		assertThat(sent).isZero();
		verify(assistantService, never()).addBot(any());
	}

	@Test
	void atOdtuASessionSharingItsMeetRoomWithANeighbourGetsNoBot() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting agreed = meeting("https://meet.google.com/aaa-bbbb-ccc");
		agreed.setRecordConsentMentorAt(now.minusSeconds(3600));
		agreed.setRecordConsentMenteeAt(now.minusSeconds(3600));
		// The mentor's next session, right after this one, in the same personal room.
		Meeting next = meeting("https://meet.google.com/aaa-bbbb-ccc");
		next.setTranscribeRequested(false);
		next.setScheduledAt(agreed.getScheduledAt().plusSeconds(3600));
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(agreed));
		when(meetingRepository.findByMeetLinkContainingIgnoreCaseAndStatusNotAndScheduledAtBetween(
				any(), any(), any(), any())).thenReturn(List.of(agreed, next));

		assertThat(dispatcherFor("ODTU").dispatchDueMeetings(now)).isZero();

		verify(assistantService, never()).addBot(any());
	}

	@Test
	void sendsOneBotPerMeetLinkAndMarksCopiesDispatched() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting first = meeting("https://meet.google.com/aaa-bbbb-ccc");
		Meeting copy = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(first, copy));
		when(assistantService.addBot(any())).thenReturn(
				new AddBotResponse("bot-1", "google_meet", "aaa-bbbb-ccc", "joining", "Mentor Bot"));

		int sent = dispatcher.dispatchDueMeetings(now);

		assertThat(sent).isEqualTo(1);
		ArgumentCaptor<AddBotRequest> captor = ArgumentCaptor.forClass(AddBotRequest.class);
		verify(assistantService).addBot(captor.capture());
		assertThat(captor.getValue().meetingUrl()).isEqualTo("https://meet.google.com/aaa-bbbb-ccc");
		verify(meetingRepository).markBotDispatched(List.of(first.getId(), copy.getId()), now);
		verify(meetingRepository, never()).markEndedAtProvider(any(), any());
	}

	@Test
	void onlyLooksBackOneHourSoAStaleSlotStopsRetrying() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of());

		dispatcher.dispatchDueMeetings(now);

		ArgumentCaptor<Instant> from = ArgumentCaptor.forClass(Instant.class);
		ArgumentCaptor<Instant> until = ArgumentCaptor.forClass(Instant.class);
		verify(meetingRepository).findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), from.capture(), until.capture());
		assertThat(from.getValue()).isEqualTo(Instant.parse("2026-09-02T11:00:00Z"));
		assertThat(until.getValue()).isEqualTo(Instant.parse("2026-09-02T12:02:00Z"));
	}

	@Test
	void leavesMeetingsUndispatchedWhenTheProviderFailsTemporarily() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));
		when(assistantService.addBot(any())).thenThrow(new IllegalStateException("provider down"));

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(meetingRepository, never()).markBotDispatched(any(), any());
		verify(meetingRepository, never()).markEndedAtProvider(any(), any());
	}

	@Test
	void recordsTheMeetingAsDispatchedWhenTheProviderAlreadyHasABotThere() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));
		when(assistantService.addBot(any())).thenThrow(
				HttpClientErrorException.create(HttpStatus.CONFLICT, "Conflict", null, null, null));

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(meetingRepository).markBotDispatched(List.of(meeting.getId()), now);
		verify(meetingRepository, never()).markEndedAtProvider(any(), any());
	}

	@Test
	void stopsRetryingWhenTheMeetingHasAlreadyEndedAtTheProvider() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));
		when(assistantService.addBot(any())).thenThrow(new IllegalStateException("The meeting has ended"));

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(meetingRepository).markEndedAtProvider(List.of(meeting.getId()), now);
		verify(meetingRepository, never()).markBotDispatched(any(), any());
	}

	@Test
	void retriesWhenTheProviderCannotFindAnEmptyRoomYet() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));
		when(assistantService.addBot(any())).thenThrow(new IllegalStateException("404 meeting not found"));

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(meetingRepository, never()).markBotDispatched(any(), any());
		verify(meetingRepository, never()).markEndedAtProvider(any(), any());
	}

	@Test
	void stillSendsTheBotWhenTheMeetingAlreadyStarted() {
		Instant now = Instant.parse("2026-09-02T12:20:00Z");
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		meeting.setScheduledAt(Instant.parse("2026-09-02T12:00:00Z"));
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));
		when(assistantService.addBot(any())).thenReturn(
				new AddBotResponse("bot-1", "google_meet", "aaa-bbbb-ccc", "joining", "Mentor Bot"));

		assertThat(dispatcher.dispatchDueMeetings(now)).isEqualTo(1);
		verify(meetingRepository).markBotDispatched(List.of(meeting.getId()), now);
	}

	@Test
	void skipsMeetingsThatHaveAlreadyEnded() {
		Instant now = Instant.parse("2026-09-02T13:05:00Z");
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(assistantService, never()).addBot(any());
	}

	@Test
	void skipsMeetingsWithoutAMeetLink() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting meeting = meeting(null);
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(assistantService, never()).addBot(any());
	}

	@Test
	void stopsTheBotWhenTheSessionWasCancelledWhileItWasOnItsWay() {
		Instant now = Instant.parse("2026-09-02T11:57:00Z");
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));
		when(assistantService.addBot(any())).thenReturn(
				new AddBotResponse("bot-1", "google_meet", "aaa-bbbb-ccc", "joining", "Mentor Bot"));
		when(meetingRepository.markBotDispatched(List.of(meeting.getId()), now)).thenReturn(0);

		int sent = dispatcher.dispatchDueMeetings(now);

		assertThat(sent).isZero();
		verify(assistantService).stopBot("google_meet", "aaa-bbbb-ccc");
	}

	@Test
	void keepsTheBotWhileAnySessionInTheRoomIsStillPlanned() {
		Instant now = Instant.parse("2026-09-02T11:57:00Z");
		Meeting first = meeting("https://meet.google.com/aaa-bbbb-ccc");
		Meeting copy = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(first, copy));
		when(assistantService.addBot(any())).thenReturn(
				new AddBotResponse("bot-1", "google_meet", "aaa-bbbb-ccc", "joining", "Mentor Bot"));
		when(meetingRepository.markBotDispatched(List.of(first.getId(), copy.getId()), now)).thenReturn(1);

		assertThat(dispatcher.dispatchDueMeetings(now)).isEqualTo(1);
		verify(assistantService, never()).stopBot(any(), any());
	}

	private static Meeting meeting(String meetLink) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMeetLink(meetLink);
		meeting.setTranscribeRequested(true);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		meeting.setScheduledAt(Instant.parse("2026-09-02T12:00:00Z"));
		meeting.setDurationMinutes(60);
		return meeting;
	}
}
