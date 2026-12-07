package com.dps.teknokent.service;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingAssistantShare;
import com.dps.teknokent.repository.MeetingAssistantShareRepository;

class PeerRecordingRetentionTest {

	private static final Instant NOW = Instant.parse("2026-12-05T00:30:00Z");

	private final MeetingAssistantShareRepository shares = mock(MeetingAssistantShareRepository.class);
	private final ObjectStorage storage = mock(ObjectStorage.class);

	@Test
	void deletesTheFilesThenTheRowOfRecordingsOlderThanTheRetention() {
		MeetingAssistantShare share = share("meetings/a/transcript.json", "meetings/a/report.json");
		when(shares.findRecordingsHeldBefore(NOW.minus(Duration.ofDays(30)))).thenReturn(List.of(share));
		when(storage.isConfigured()).thenReturn(true);

		retention("30").deleteExpired();

		verify(storage).delete("meetings/a/transcript.json");
		verify(storage).delete("meetings/a/report.json");
		verify(shares).delete(share);
	}

	@Test
	void keepsTheRowWhenAFileCannotBeDeletedSoTheNextRunTriesAgain() {
		MeetingAssistantShare share = share("meetings/a/transcript.json", null);
		when(shares.findRecordingsHeldBefore(NOW.minus(Duration.ofDays(90)))).thenReturn(List.of(share));
		when(storage.isConfigured()).thenReturn(true);
		doThrow(new IllegalStateException("bucket away")).when(storage).delete("meetings/a/transcript.json");

		retention("").deleteExpired();

		verify(shares, never()).delete(share);
	}

	@Test
	void withoutStorageTheRecordingIsOnlyInTheRow() {
		MeetingAssistantShare share = share(null, null);
		share.setTranscript("[]");
		when(shares.findRecordingsHeldBefore(NOW.minus(Duration.ofDays(90)))).thenReturn(List.of(share));
		when(storage.isConfigured()).thenReturn(false);

		retention("").deleteExpired();

		verify(storage, never()).delete(org.mockito.ArgumentMatchers.anyString());
		verify(shares).delete(share);
	}

	@Test
	void atTeknokentTheMeetingAssistantsSharesAreTheTeamsAndStay() {
		retention("", "TEKNOKENT").deleteExpired();

		verifyNoInteractions(shares, storage);
	}

	private PeerRecordingRetention retention(String days) {
		return retention(days, "ODTU");
	}

	private PeerRecordingRetention retention(String days, String edition) {
		PeerRecordingSettings settings = new PeerRecordingSettings("", "", new MeetingProviderStatus("", ""), days, "",
				"");
		return new PeerRecordingRetention(shares, storage, settings, new EditionService(edition),
				Clock.fixed(NOW, ZoneOffset.UTC));
	}

	private static MeetingAssistantShare share(String transcriptKey, String reportKey) {
		MeetingAssistantShare share = MeetingAssistantShare.emptyFor(new Meeting());
		share.setTranscriptS3Key(transcriptKey);
		share.setReportS3Key(reportKey);
		return share;
	}
}
