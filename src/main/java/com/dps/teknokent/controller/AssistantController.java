package com.dps.teknokent.controller;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.requests.AddBotRequest;
import com.dps.teknokent.dto.responses.AddBotResponse;
import com.dps.teknokent.dto.responses.BotStateResponse;
import com.dps.teknokent.dto.responses.MeetingReportResponse;
import com.dps.teknokent.dto.responses.TranscriptResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.AssistantService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * Each call acts for the user behind the verified bearer token and only on a meeting they take part in (or as an
 * admin); a request without an account session is refused. The checks live in {@link AssistantService}.
 * A failing meeting provider is a 502 with a fixed text (see {@code GlobalExceptionHandler}).
 */
@RestController
@RequiredArgsConstructor
public class AssistantController {

	private final AssistantService assistantService;

	@PostMapping("/api/assistant/bots")
	@ResponseStatus(HttpStatus.CREATED)
	public AddBotResponse addBot(
			@Valid @RequestBody AddBotRequest request) {
		return assistantService.addAdHocBot(CurrentActor.requireSignedIn(), request);
	}

	@GetMapping("/api/assistant/transcripts/{platform}/{nativeMeetingId}")
	public TranscriptResponse getTranscript(
			@PathVariable String platform,
			@PathVariable String nativeMeetingId) {
		return assistantService.getTranscript(CurrentActor.requireSignedIn(), platform, nativeMeetingId);
	}

	@GetMapping("/api/assistant/bots/{platform}/{nativeMeetingId}")
	public BotStateResponse getBotState(
			@PathVariable String platform,
			@PathVariable String nativeMeetingId) {
		return assistantService.botState(CurrentActor.requireSignedIn(), platform, nativeMeetingId);
	}

	@DeleteMapping("/api/assistant/bots/{platform}/{nativeMeetingId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void stopBot(
			@PathVariable String platform,
			@PathVariable String nativeMeetingId) {
		assistantService.stopBot(CurrentActor.requireSignedIn(), platform, nativeMeetingId);
	}

	@PostMapping("/api/assistant/bots/{platform}/{nativeMeetingId}/report")
	public MeetingReportResponse generateMeetingReport(
			@PathVariable String platform,
			@PathVariable String nativeMeetingId) {
		return assistantService.generateMeetingReport(CurrentActor.requireSignedIn(), platform, nativeMeetingId);
	}
}
