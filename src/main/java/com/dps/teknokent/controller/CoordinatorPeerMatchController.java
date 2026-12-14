package com.dps.teknokent.controller;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.requests.CreatePeerHandMatchRequest;
import com.dps.teknokent.dto.requests.PeerCancellationRequest;
import com.dps.teknokent.dto.responses.CoordinatorPeerMatchResponse;
import com.dps.teknokent.dto.responses.MentorAvailabilitySlotResponse;
import com.dps.teknokent.dto.responses.PeerHandMatchCandidatesResponse;
import com.dps.teknokent.dto.responses.PeerHandMatchResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.CoordinatorPeerHandMatchService;
import com.dps.teknokent.service.CoordinatorPeerMatchService;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/coordinator/peer-matches")
@RequiredArgsConstructor
@Tag(name = "Coordinator mentorships")
public class CoordinatorPeerMatchController {

	private final CoordinatorPeerMatchService coordinatorPeerMatchService;
	private final CoordinatorPeerHandMatchService coordinatorPeerHandMatchService;

	/** The peer matches of one program, or of every running program whose peer mentoring the caller runs. ODTÜ only. */
	@GetMapping
	public List<CoordinatorPeerMatchResponse> list(
			@RequestParam(required = false) UUID programId,
			@RequestParam(required = false) UUID actorId) {
		return coordinatorPeerMatchService.list(CurrentActor.resolve(actorId), programId);
	}

	/** "Yeni eşleşme": the program's students and peer mentors the coordinator may pair. */
	@GetMapping("/candidates")
	public PeerHandMatchCandidatesResponse candidates(
			@RequestParam UUID programId,
			@RequestParam(required = false) UUID actorId) {
		return coordinatorPeerHandMatchService.candidates(CurrentActor.resolve(actorId), programId);
	}

	/** The mentor's free times the two may meet in. */
	@GetMapping("/slots")
	public List<MentorAvailabilitySlotResponse> slots(
			@RequestParam UUID programId,
			@RequestParam UUID mentorId,
			@RequestParam UUID studentId,
			@RequestParam(required = false) UUID actorId) {
		return coordinatorPeerHandMatchService.slots(CurrentActor.resolve(actorId), programId, mentorId, studentId);
	}

	/** Pairs a student with a peer mentor and proposes the first session's time to both. */
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public PeerHandMatchResponse match(@Valid @RequestBody CreatePeerHandMatchRequest request) {
		return coordinatorPeerHandMatchService.match(CurrentActor.resolve(request.actorId()), request);
	}

	/** Ends a peer match of the caller's program; its sessions still to come are cancelled. */
	@PostMapping("/{requestId}/end")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void end(
			@PathVariable UUID requestId,
			@Valid @RequestBody(required = false) @Nullable PeerCancellationRequest request,
			@RequestParam(required = false) UUID actorId) {
		coordinatorPeerHandMatchService.end(CurrentActor.resolve(actorId), requestId,
				request == null ? null : request.reason());
	}
}
