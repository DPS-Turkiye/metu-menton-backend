package com.dps.teknokent.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.dto.requests.AddBotRequest;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class MeetingTranscriptBotDispatcher {

	private final MeetingRepository meetingRepository;
	private final AssistantService assistantService;
	private final RecordingConsentGate consentGate;

	// No transaction around the Vexa calls: each is a network round trip that must not hold a pool connection.
	public int dispatchDueMeetings(Instant now) {
		Instant from = now.minus(TranscriptBotConstants.DISPATCH_LOOKBACK_HOURS, ChronoUnit.HOURS);
		Instant until = now.plus(TranscriptBotConstants.DISPATCH_LOOKAHEAD_MINUTES, ChronoUnit.MINUTES);
		List<Meeting> due = meetingRepository
				.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
						MeetingStatus.SCHEDULED, from, until);

		Map<String, List<Meeting>> byLink = new LinkedHashMap<>();
		for (Meeting meeting : due) {
			String link = meeting.getMeetLink();
			if (link == null || link.isBlank() || !consentGate.mayDispatch(meeting)) {
				continue;
			}
			Integer durationMinutes = meeting.getDurationMinutes();
			int duration = durationMinutes == null
					? TranscriptBotConstants.DEFAULT_DURATION_MINUTES
					: durationMinutes;
			Instant endsAt = meeting.getScheduledAt().plus(duration, ChronoUnit.MINUTES);
			if (now.isAfter(endsAt)) {
				continue;
			}
			byLink.computeIfAbsent(link.trim(), ignored -> new ArrayList<>()).add(meeting);
		}

		int sent = 0;
		Instant dispatchedAt = now;
		for (Map.Entry<String, List<Meeting>> entry : byLink.entrySet()) {
			List<UUID> ids = entry.getValue().stream().map(Meeting::getId).toList();
			try {
				assistantService.addBot(new AddBotRequest(entry.getKey()));
			} catch (HttpClientErrorException.Conflict alreadyThere) {
				// Vexa answers 409 when a bot is already in this meeting, e.g. a previous send that outran the read
				// timeout. Record it so the watchdog tracks that bot instead of re-sending every tick.
				meetingRepository.markBotDispatched(ids, dispatchedAt);
				continue;
			} catch (RuntimeException error) {
				log.warn("Transcript bot could not join {}: {}", entry.getKey(), error.getMessage());
				if (isUnrecoverableJoinFailure(error)) {
					meetingRepository.markEndedAtProvider(ids, dispatchedAt);
				}
				continue;
			}
			if (meetingRepository.markBotDispatched(ids, dispatchedAt) == 0) {
				// Every session in the room was cancelled while the bot was on its way: nothing would ever watch it.
				leave(entry.getKey());
				continue;
			}
			sent++;
		}
		return sent;
	}

	private void leave(String link) {
		MeetingUrlParser.tryParse(link).ifPresent(parsed -> {
			try {
				assistantService.stopBot(parsed.platform(), parsed.nativeMeetingId());
			} catch (RuntimeException error) {
				log.warn("Could not stop the bot of a cancelled session: {}", error.getMessage());
			}
		});
	}

	static boolean isUnrecoverableJoinFailure(Throwable error) {
		String text = error.getMessage() == null ? "" : error.getMessage().toLowerCase(Locale.ROOT);
		return text.contains("ended")
				|| text.contains("finished")
				|| text.contains("no longer")
				|| text.contains("destroyed");
	}
}
