package com.dps.teknokent.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.responses.RealtimeTokenResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.RealtimeTokenService;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/realtime")
@RequiredArgsConstructor
@Tag(name = "Realtime")
public class RealtimeTokenController {

	private final RealtimeTokenService realtimeTokenService;

	/**
	 * For the signed-in caller and their own team only. The browser calls this directly, so nothing in the request
	 * may name whom the token is for: any body is ignored.
	 */
	@PostMapping("/token")
	public RealtimeTokenResponse issue() {
		return realtimeTokenService.issueForOwnTeam(CurrentActor.requireSignedIn(), CurrentActor.signedInAt());
	}
}
