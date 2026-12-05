package com.dps.teknokent.service;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * Runs the Meet link job on a thread of its own. The scheduled jobs share a small pool, and Google can answer slowly
 * without failing, so the tick only hands the run over and returns; a tick that finds a run still going skips. No
 * TaskScheduler bean is made for this, since one would replace the pool every other job runs on.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "app.google-meet", name = "enabled", havingValue = "true")
public class MeetLinkScheduler {

	private final MeetLinkService meetLinkService;
	private final ExecutorService worker = Executors.newSingleThreadExecutor(
			Thread.ofPlatform().name("meet-link").daemon(true).factory());
	private final AtomicBoolean running = new AtomicBoolean();

	public MeetLinkScheduler(MeetLinkService meetLinkService) {
		this.meetLinkService = meetLinkService;
	}

	@Scheduled(fixedDelayString = "${app.google-meet.interval-ms:30000}")
	public void createMissingLinks() {
		if (!running.compareAndSet(false, true)) {
			return;
		}
		try {
			worker.execute(() -> {
				try {
					meetLinkService.createMissingLinks();
				} catch (RuntimeException failure) {
					// Off the scheduler's thread its error handler no longer logs this.
					log.warn("Google Meet link job failed", failure);
				} finally {
					running.set(false);
				}
			});
		} catch (RuntimeException rejected) {
			running.set(false);
			throw rejected;
		}
	}

	/** Lets a run that is talking to Google save its link, so the space it made isn't lost. */
	@PreDestroy
	void stop() throws InterruptedException {
		worker.shutdown();
		if (!worker.awaitTermination(10, TimeUnit.SECONDS)) {
			worker.shutdownNow();
		}
	}
}
