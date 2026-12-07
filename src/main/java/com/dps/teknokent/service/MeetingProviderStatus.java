package com.dps.teknokent.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Whether the transcript bot's provider (Vexa) is set up. Its client is built either way so a deployment without
 * one still starts; this says when there is nothing to call, so the bot jobs and the recording switch stay quiet
 * instead of failing on every tick.
 */
@Component
public class MeetingProviderStatus {

	private final boolean configured;

	public MeetingProviderStatus(
			@Value("${meeting.provider.base-url:}") String baseUrl,
			@Value("${meeting.provider.api-key:}") String apiKey) {
		this.configured = !baseUrl.isBlank() && !apiKey.isBlank();
	}

	public boolean isConfigured() {
		return configured;
	}
}
