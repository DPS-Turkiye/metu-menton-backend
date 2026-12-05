package com.dps.teknokent.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

import com.dps.teknokent.domain.AiFeature;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.dto.provider.ProviderBotDetails;
import com.dps.teknokent.dto.responses.MeetingReportResponse;
import com.dps.teknokent.dto.responses.TranscriptResponse;
import com.dps.teknokent.dto.responses.TranscriptSegmentResponse;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class MeetingTranscriptBotWatchdog {

	private final MeetingRepository meetingRepository;
	private final MeetingService meetingService;
	private final AssistantService assistantService;
	private final MeetingAssistantShareService shareService;
	private final TranscriptCleanupService transcriptCleanupService;
	private final AiFeatures aiFeatures;
	private final RecordingConsentGate consentGate;
	private final Executor reportExecutor;
	private final ConcurrentHashMap<String, Instant> emptySince = new ConcurrentHashMap<>();
	private final ConcurrentHashMap<String, Boolean> sawHumans = new ConcurrentHashMap<>();

	public MeetingTranscriptBotWatchdog(MeetingRepository meetingRepository, MeetingService meetingService,
			AssistantService assistantService, MeetingAssistantShareService shareService,
			TranscriptCleanupService transcriptCleanupService, AiFeatures aiFeatures,
			RecordingConsentGate consentGate, @Qualifier("aiTaskExecutor") Executor reportExecutor) {
		this.meetingRepository = meetingRepository;
		this.meetingService = meetingService;
		this.assistantService = assistantService;
		this.shareService = shareService;
		this.transcriptCleanupService = transcriptCleanupService;
		this.aiFeatures = aiFeatures;
		this.consentGate = consentGate;
		this.reportExecutor = reportExecutor;
	}

	public int closeFinishedMeetings(Instant now) {
		List<Meeting> live = meetingRepository
				.findByTranscribeRequestedTrueAndBotDispatchedAtIsNotNullAndStatus(MeetingStatus.SCHEDULED);
		Map<String, Candidate> candidates = candidatesByNativeId(live, now);
		if (candidates.isEmpty()) {
			return 0;
		}

		Optional<Set<String>> running = runningBotKeys();
		if (running.isEmpty()) {
			return 0;
		}

		int closed = 0;
		for (Candidate candidate : candidates.values()) {
			if (!shouldClose(candidate, running.get(), now)) {
				continue;
			}
			// One meeting that cannot be closed must not keep the rest of this tick's meetings open.
			try {
				closed += closeAsStopped(candidate);
			} catch (RuntimeException error) {
				log.warn("Could not close meeting {}", candidate.nativeMeetingId, error);
			}
		}
		return closed;
	}

	private boolean shouldClose(Candidate candidate, Set<String> running, Instant now) {
		String key = AssistantService.botKey(candidate.platform, candidate.nativeMeetingId);
		boolean botStillThere = running.contains(key);
		if (!botStillThere) {
			forget(key);
			return true;
		}

		ProviderBotDetails details = botDetails(candidate);
		if (ProviderMeetingPresence.looksFinished(details == null ? null : details.status())) {
			forget(key);
			return true;
		}

		int humans = ProviderMeetingPresence.humanCount(details);
		if (humans > 0) {
			sawHumans.put(key, Boolean.TRUE);
			emptySince.remove(key);
		} else if (humans == 0 && sawHumans.containsKey(key)) {
			Instant firstEmpty = emptySince.putIfAbsent(key, now);
			Instant emptyFrom = firstEmpty == null ? now : firstEmpty;
			if (!now.isBefore(emptyFrom.plus(TranscriptBotConstants.EMPTY_ROOM))) {
				forget(key);
				return true;
			}
		}

		if (candidate.slotEndsAt != null && now.isAfter(
				candidate.slotEndsAt.plus(TranscriptBotConstants.SLOT_GRACE_MINUTES, ChronoUnit.MINUTES))) {
			forget(key);
			return true;
		}
		return false;
	}

	/**
	 * A peer session closed while its bot was in the room (PeerBotRecall): once the closing transaction has committed,
	 * the bot leaves and, unless the session was deleted or its person erased, what it heard until the stop is
	 * stored, as when the watchdog closes a session itself. Off the request thread, so a slow provider delays nobody.
	 */
	@TransactionalEventListener(fallbackExecution = true)
	public void onPeerBotRecalled(PeerBotRecall.Recalled recalled) {
		String link = recalled.meetLink();
		if (link == null || link.isBlank()) {
			return;
		}
		MeetingUrlParser.tryParse(link.trim()).ifPresent(parsed -> {
			try {
				reportExecutor.execute(() -> {
					try {
						assistantService.stopBot(parsed.platform(), parsed.nativeMeetingId());
					} catch (RuntimeException error) {
						log.warn("Could not stop the bot of a closed peer session: {}", error.getMessage());
					}
					if (recalled.keep()) {
						storeTranscriptAndReport(List.of(recalled.meetingId()), parsed.platform(),
								parsed.nativeMeetingId());
					}
				});
			} catch (RuntimeException rejected) {
				log.warn("Could not send the bot of a closed peer session out: {}", rejected.getMessage());
			}
		});
	}

	private int closeAsStopped(Candidate candidate) {
		try {
			assistantService.stopBot(candidate.platform, candidate.nativeMeetingId);
		} catch (RuntimeException error) {
			log.warn("Could not stop leftover bot {}: {}", candidate.nativeMeetingId, error.getMessage());
		}
		List<UUID> stopped = meetingService.markBotStopped(candidate.nativeMeetingId);
		if (stopped.isEmpty()) {
			return 0;
		}
		log.info("Meeting {} ended without a stop request; closing {} row(s)",
				candidate.nativeMeetingId, stopped.size());
		// The report is an AI call of up to minutes; off the scheduler thread it does not delay the next bot dispatch.
		// The meeting is already closed, so it is picked up here only once.
		reportExecutor.execute(() -> storeTranscriptAndReport(stopped, candidate.platform, candidate.nativeMeetingId));
		return stopped.size();
	}

	private @Nullable ProviderBotDetails botDetails(Candidate candidate) {
		try {
			return assistantService.botDetails(candidate.platform, candidate.nativeMeetingId);
		} catch (RuntimeException error) {
			log.debug("Could not read bot details for {}: {}", candidate.nativeMeetingId, error.getMessage());
			return null;
		}
	}

	private record Candidate(String nativeMeetingId, String platform, @Nullable Instant slotEndsAt) {
	}

	private Map<String, Candidate> candidatesByNativeId(List<Meeting> live, Instant now) {
		Map<String, Candidate> candidates = new LinkedHashMap<>();
		Instant joinGraceCutoff = now.minus(
				TranscriptBotConstants.JOIN_GRACE_MINUTES, ChronoUnit.MINUTES);
		for (Meeting meeting : live) {
			Instant dispatchedAt = meeting.getBotDispatchedAt();
			if (dispatchedAt == null || dispatchedAt.isAfter(joinGraceCutoff)) {
				continue;
			}
			String meetLink = meeting.getMeetLink();
			if (meetLink == null || meetLink.isBlank()) {
				continue;
			}
			try {
				MeetingUrlParser.Parsed parsed = MeetingUrlParser.parse(meetLink);
				Integer durationMinutes = meeting.getDurationMinutes();
				int duration = durationMinutes == null
						? TranscriptBotConstants.DEFAULT_DURATION_MINUTES
						: durationMinutes;
				Instant scheduledAt = meeting.getScheduledAt();
				Instant endsAt = scheduledAt == null
						? null
						: scheduledAt.plus(duration, ChronoUnit.MINUTES);
				Candidate next = new Candidate(parsed.nativeMeetingId(), parsed.platform(), endsAt);
				candidates.merge(parsed.nativeMeetingId(), next, (left, right) -> {
					if (left.slotEndsAt == null) {
						return right;
					}
					if (right.slotEndsAt == null) {
						return left;
					}
					return right.slotEndsAt.isAfter(left.slotEndsAt) ? right : left;
				});
			} catch (RuntimeException unsupportedLink) {
				log.debug("Skipping unsupported meeting link {}", meetLink);
			}
		}
		return candidates;
	}

	private Optional<Set<String>> runningBotKeys() {
		try {
			return assistantService.runningBotKeys();
		} catch (RuntimeException error) {
			log.warn("Could not read running bots from the provider: {}", error.getMessage());
			return Optional.empty();
		}
	}

	private void forget(String key) {
		emptySince.remove(key);
		sawHumans.remove(key);
	}

	private void storeTranscriptAndReport(List<UUID> stoppedIds, String platform, String nativeMeetingId) {
		// Every meeting on the Meet code was closed, but only one both people agreed to record keeps what the bot
		// heard, cut to its own time.
		RecordingConsentGate.Keep keep = consentGate.keep(stoppedIds);
		List<UUID> meetingIds = keep.meetingIds();
		if (meetingIds.isEmpty()) {
			return;
		}
		RecordingConsentGate.Window window = keep.window();
		List<TranscriptSegmentResponse> segments = List.of();
		try {
			TranscriptResponse transcript = window == null
					? assistantService.getTranscript(platform, nativeMeetingId)
					: assistantService.getTranscript(platform, nativeMeetingId, window.from(), window.until());
			segments = transcript == null || transcript.segments() == null
					? List.of()
					: transcriptCleanupService.clean(transcript.segments());
			for (UUID meetingId : meetingIds) {
				shareService.storeGeneratedTranscript(meetingId, segments);
			}
		} catch (RuntimeException error) {
			log.warn("Could not store the transcript for {}: {}", nativeMeetingId, error.getMessage());
		}
		if (segments.isEmpty()) {
			return;
		}
		if (!aiFeatures.isEnabled(AiFeature.MEETING_REPORT)) {
			log.debug("Meeting reports are switched off; kept only the transcript for {}", nativeMeetingId);
			return;
		}
		try {
			MeetingReportResponse report = assistantService.generateMeetingReport(segments);
			for (UUID meetingId : meetingIds) {
				shareService.storeGeneratedReport(meetingId, report);
			}
		} catch (RuntimeException error) {
			log.warn("Could not store the report for {}: {}", nativeMeetingId, error.getMessage());
		}
	}
}
