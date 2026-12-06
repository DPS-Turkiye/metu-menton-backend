package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

@ExtendWith(MockitoExtension.class)
class TranscriptFetchRetryTest {

	private static final Instant HELD = Instant.parse("2026-12-01T10:00:00Z");

	@Mock
	private MeetingRepository meetingRepository;

	@Test
	void theWaitDoublesFromAMinuteUpToTwelveHours() {
		assertThat(TranscriptFetchRetry.wait(1)).isEqualTo(Duration.ofMinutes(1));
		assertThat(TranscriptFetchRetry.wait(2)).isEqualTo(Duration.ofMinutes(2));
		assertThat(TranscriptFetchRetry.wait(5)).isEqualTo(Duration.ofMinutes(16));
		assertThat(TranscriptFetchRetry.wait(11)).isEqualTo(Duration.ofHours(12));
		assertThat(TranscriptFetchRetry.wait(500)).isEqualTo(Duration.ofHours(12));
	}

	@Test
	void aFailedTrySetsTheNextOneAndCountsIt() {
		Meeting meeting = meeting();
		meeting.setTranscriptAttempts(2);
		when(meetingRepository.findAllForUpdate(List.of(meeting.getId()))).thenReturn(List.of(meeting));
		Instant now = HELD.plus(Duration.ofHours(1));

		retry().failed(List.of(meeting.getId()), now);

		assertThat(meeting.getTranscriptAttempts()).isEqualTo(3);
		assertThat(meeting.getTranscriptRetryAt()).isEqualTo(now.plus(Duration.ofMinutes(4)));
		assertThat(meeting.getTranscriptFailedAt()).isNull();
	}

	@Test
	void aboutFiveDaysAfterTheSessionTheTriesAreGivenUp() {
		Meeting meeting = meeting();
		meeting.setTranscriptAttempts(15);
		meeting.setTranscriptRetryAt(HELD);
		when(meetingRepository.findAllForUpdate(List.of(meeting.getId()))).thenReturn(List.of(meeting));
		// The session ended at 10:45; the next wait (12 h) would run past five days after that.
		Instant now = HELD.plus(Duration.ofDays(5)).minus(Duration.ofHours(1));

		retry().failed(List.of(meeting.getId()), now);

		assertThat(meeting.getTranscriptRetryAt()).isNull();
		assertThat(meeting.getTranscriptFailedAt()).isEqualTo(now);
	}

	@Test
	void aTranscriptThatCameClearsTheWaitingTry() {
		Meeting meeting = meeting();
		meeting.setTranscriptAttempts(4);
		meeting.setTranscriptRetryAt(HELD.plus(Duration.ofHours(2)));
		when(meetingRepository.findAllForUpdate(List.of(meeting.getId()))).thenReturn(List.of(meeting));

		retry().done(List.of(meeting.getId()));

		assertThat(meeting.getTranscriptRetryAt()).isNull();
		assertThat(meeting.getTranscriptAttempts()).isZero();
	}

	@Test
	void takingTheDueTriesLeasesThemSoTheNextTickDoesNotStartThemAgainButALostOneComesBack() {
		Meeting meeting = meeting();
		meeting.setMeetLink("https://meet.google.com/aaa-bbbb-ccc");
		Instant now = HELD.plus(Duration.ofHours(3));
		meeting.setTranscriptRetryAt(now.minus(Duration.ofMinutes(1)));
		when(meetingRepository.findTranscriptRetriesDue(now)).thenReturn(List.of(meeting));

		List<TranscriptFetchRetry.Due> due = retry().takeDue(now);

		assertThat(due).containsExactly(
				new TranscriptFetchRetry.Due(meeting.getId(), "https://meet.google.com/aaa-bbbb-ccc"));
		assertThat(meeting.getTranscriptRetryAt()).isEqualTo(now.plus(TranscriptFetchRetry.LEASE));
	}

	@Test
	void aDeletedOrCancelledSessionStopsWaitingInsteadOfBeingTakenAgain() {
		Instant now = HELD.plus(Duration.ofHours(3));
		Meeting deleted = meeting();
		deleted.setTranscriptAttempts(2);
		deleted.setTranscriptRetryAt(now.minus(Duration.ofMinutes(1)));
		deleted.setRecordingDeletedAt(now.minus(Duration.ofMinutes(30)));
		Meeting cancelled = meeting();
		cancelled.setTranscriptAttempts(1);
		cancelled.setTranscriptRetryAt(now.minus(Duration.ofMinutes(1)));
		cancelled.setStatus(MeetingStatus.CANCELLED);
		when(meetingRepository.findTranscriptRetriesDue(now)).thenReturn(List.of(deleted, cancelled));

		assertThat(retry().takeDue(now)).isEmpty();

		for (Meeting meeting : List.of(deleted, cancelled)) {
			assertThat(meeting.getTranscriptRetryAt()).isNull();
			assertThat(meeting.getTranscriptAttempts()).isZero();
			assertThat(meeting.getTranscriptFailedAt()).isNull();
		}
	}

	@Test
	void aTryStillDueFiveDaysAfterTheSessionIsGivenUpRatherThanTakenSoALostTryEnds() {
		Meeting meeting = meeting();
		meeting.setTranscriptAttempts(3);
		Instant now = HELD.plus(Duration.ofDays(5)).plus(Duration.ofHours(1));
		meeting.setTranscriptRetryAt(now.minus(Duration.ofMinutes(1)));
		when(meetingRepository.findTranscriptRetriesDue(now)).thenReturn(List.of(meeting));

		assertThat(retry().takeDue(now)).isEmpty();

		assertThat(meeting.getTranscriptRetryAt()).isNull();
		assertThat(meeting.getTranscriptFailedAt()).isEqualTo(now);
	}

	@Test
	void aTryThatFailedAfterTheRecordingWasDeletedIsNotSetAgain() {
		Meeting meeting = meeting();
		meeting.setTranscriptAttempts(2);
		meeting.setTranscriptRetryAt(HELD.plus(Duration.ofHours(2)));
		meeting.setRecordingDeletedAt(HELD.plus(Duration.ofHours(2)));
		when(meetingRepository.findAllForUpdate(List.of(meeting.getId()))).thenReturn(List.of(meeting));

		retry().failed(List.of(meeting.getId()), HELD.plus(Duration.ofHours(3)));

		assertThat(meeting.getTranscriptRetryAt()).isNull();
		assertThat(meeting.getTranscriptAttempts()).isZero();
		assertThat(meeting.getTranscriptFailedAt()).isNull();
	}

	@Test
	void givingUpStopsTheTriesAsFailed() {
		Meeting meeting = meeting();
		meeting.setTranscriptRetryAt(HELD.plus(Duration.ofHours(1)));
		when(meetingRepository.findAllForUpdate(List.of(meeting.getId()))).thenReturn(List.of(meeting));
		Instant now = HELD.plus(Duration.ofHours(2));

		retry().giveUp(List.of(meeting.getId()), now);

		assertThat(meeting.getTranscriptRetryAt()).isNull();
		assertThat(meeting.getTranscriptFailedAt()).isEqualTo(now);
	}

	private TranscriptFetchRetry retry() {
		return new TranscriptFetchRetry(meetingRepository);
	}

	private static Meeting meeting() {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setScheduledAt(HELD);
		meeting.setDurationMinutes(45);
		return meeting;
	}
}
