package com.dps.teknokent.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.responses.CoordinatorPeerMatchResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.CoordinatorPeerMatchService;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/coordinator/peer-matches")
@RequiredArgsConstructor
@Tag(name = "Coordinator mentorships")
public class CoordinatorPeerMatchController {

	private final CoordinatorPeerMatchService coordinatorPeerMatchService;

	/** The peer matches of one program, or of every running program whose peer mentoring the caller runs. ODTÜ only. */
	@GetMapping
	public List<CoordinatorPeerMatchResponse> list(
			@RequestParam(required = false) UUID programId,
			@RequestParam(required = false) UUID actorId) {
		return coordinatorPeerMatchService.list(CurrentActor.resolve(actorId), programId);
	}
}
