package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Instant;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.dps.teknokent.entity.MeetingAssistantShare;
import com.dps.teknokent.repository.MeetingAssistantShareRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Deletes a recorded peer session's transcript and AI meeting report {@link PeerRecordingSettings#retention} after
 * the session: the stored files first, then the row, so a file that could not be deleted is tried again the next
 * day.
 */
@Slf4j
@Component
public class PeerRecordingRetention {

	private final MeetingAssistantShareRepository shareRepository;
	private final ObjectStorage objectStorage;
	private final PeerRecordingSettings settings;
	private final Clock clock;

	@Autowired
	public PeerRecordingRetention(MeetingAssistantShareRepository shareRepository, ObjectStorage objectStorage,
			PeerRecordingSettings settings) {
		this(shareRepository, objectStorage, settings, Clock.systemUTC());
	}

	PeerRecordingRetention(MeetingAssistantShareRepository shareRepository, ObjectStorage objectStorage,
			PeerRecordingSettings settings, Clock clock) {
		this.shareRepository = shareRepository;
		this.objectStorage = objectStorage;
		this.settings = settings;
		this.clock = clock;
	}

	@Scheduled(cron = "${app.peer-recording.retention-cron:0 30 3 * * *}", zone = "Europe/Istanbul")
	public void deleteExpired() {
		Instant before = clock.instant().minus(settings.retention());
		int deleted = 0;
		for (MeetingAssistantShare share : shareRepository.findPeerRecordingsBefore(before)) {
			try {
				deleteFile(share.getTranscriptS3Key());
				deleteFile(share.getReportS3Key());
			} catch (RuntimeException failure) {
				log.warn("A recorded peer session's files could not be deleted; trying again tomorrow", failure);
				continue;
			}
			shareRepository.delete(share);
			deleted++;
		}
		if (deleted > 0) {
			log.info("Deleted {} recorded peer sessions older than {}", deleted, settings.retention());
		}
	}

	private void deleteFile(@Nullable String key) {
		if (key != null && !key.isBlank() && objectStorage.isConfigured()) {
			objectStorage.delete(key);
		}
	}
}
