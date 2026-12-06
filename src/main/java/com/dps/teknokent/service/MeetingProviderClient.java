package com.dps.teknokent.service;

import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.dto.provider.ProviderBotDetails;
import com.dps.teknokent.dto.provider.ProviderBotListResponse;
import com.dps.teknokent.dto.provider.ProviderBotResponse;
import com.dps.teknokent.dto.provider.ProviderBotStatusResponse;
import com.dps.teknokent.dto.provider.ProviderBotSummary;
import com.dps.teknokent.dto.provider.ProviderTranscriptResponse;

import tools.jackson.databind.json.JsonMapper;

@Component
public class MeetingProviderClient {

	private static final int RECENT_BOTS_SCANNED = 25;

	private final RestClient client;
	private final JsonMapper jsonMapper;
	private final String botLanguage;

	public MeetingProviderClient(RestClient meetingProviderRestClient, JsonMapper jsonMapper,
			@Value("${meeting.provider.bot-language:tr}") String botLanguage) {
		this.client = meetingProviderRestClient;
		this.jsonMapper = jsonMapper;
		this.botLanguage = botLanguage.trim();
	}

	/** What the provider answered, or null when it answered with an empty body. */
	public @Nullable ProviderBotResponse sendBot(String platform, String nativeId, String meetingUrl) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("platform", platform);
		payload.put("native_meeting_id", nativeId);
		payload.put("meeting_url", meetingUrl);
		payload.put("bot_name", ProviderMeetingPresence.BOT_NAME);
		// Only the transcript is wanted: the provider keeps no audio or video of the meeting.
		payload.put("recording_enabled", false);
		// Blank lets the provider detect the language itself.
		if (!botLanguage.isEmpty()) {
			payload.put("language", botLanguage);
		}
		Map<String, Object> automaticLeave = new LinkedHashMap<>();
		automaticLeave.put("max_wait_for_admission", TranscriptBotConstants.MAX_WAIT_FOR_ADMISSION_MS);
		automaticLeave.put("max_time_left_alone", TranscriptBotConstants.MAX_TIME_LEFT_ALONE_MS);
		payload.put("automatic_leave", automaticLeave);

		byte[] json = jsonMapper.writeValueAsBytes(payload);

		return client.post()
				.uri("/bots")
				.contentType(MediaType.APPLICATION_JSON)
				.body(json)
				.retrieve()
				.body(ProviderBotResponse.class);
	}

	public @Nullable ProviderTranscriptResponse getTranscript(String platform, String nativeMeetingId) {
		return client.get()
				.uri("/transcripts/{platform}/{nativeId}", platform, nativeMeetingId)
				.retrieve()
				.body(ProviderTranscriptResponse.class);
	}

	public @Nullable ProviderBotStatusResponse getRunningBots() {
		return client.get()
				.uri("/bots/status")
				.retrieve()
				.body(ProviderBotStatusResponse.class);
	}

	/**
	 * The newest bot the provider has for this meeting link, finished or not, or null. Vexa 0.12 has no
	 * per-meeting read, so this scans its newest-first list for the platform.
	 */
	public @Nullable ProviderBotSummary findLatestBot(String platform, String nativeMeetingId) {
		ProviderBotListResponse body = client.get()
				.uri(uri -> uri.path("/bots")
						.queryParam("platform", platform)
						.queryParam("limit", RECENT_BOTS_SCANNED)
						.build())
				.retrieve()
				.body(ProviderBotListResponse.class);
		if (body == null || body.meetings() == null) {
			return null;
		}
		return body.meetings().stream()
				.filter(bot -> nativeMeetingId.equalsIgnoreCase(bot.nativeMeetingId()))
				.findFirst()
				.orElse(null);
	}

	public @Nullable ProviderBotDetails getBot(String platform, String nativeMeetingId) {
		try {
			return client.get()
					.uri("/bots/{platform}/{nativeId}", platform, nativeMeetingId)
					.retrieve()
					.body(ProviderBotDetails.class);
		} catch (org.springframework.web.client.RestClientResponseException missing) {
			if (missing.getStatusCode().value() == 404) {
				return null;
			}
			throw missing;
		}
	}

	public void stopBot(String platform, String nativeMeetingId) {
		client.delete()
				.uri("/bots/{platform}/{nativeId}", platform, nativeMeetingId)
				.retrieve()
				.toBodilessEntity();
	}
}
