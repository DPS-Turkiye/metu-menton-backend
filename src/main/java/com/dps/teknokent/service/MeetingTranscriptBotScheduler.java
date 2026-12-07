package com.dps.teknokent.service;

import java.time.Instant;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "meeting.transcript-bot", name = "enabled", havingValue = "true", matchIfMissing = true)
public class MeetingTranscriptBotScheduler {

	private final MeetingTranscriptBotDispatcher dispatcher;
	private final MeetingTranscriptBotWatchdog watchdog;
	private final MeetingProviderStatus provider;

	@Scheduled(fixedDelayString = "${meeting.transcript-bot.interval-ms:30000}")
	public void dispatchDueTranscriptBots() {
		// Without a provider every call would fail; nothing can be recorded, so there is nothing to do.
		if (!provider.isConfigured()) {
			return;
		}
		Instant now = Instant.now();
		dispatcher.dispatchDueMeetings(now);
		watchdog.closeFinishedMeetings(now);
		watchdog.retryDueTranscripts(now);
	}
}
