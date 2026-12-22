package com.dps.teknokent.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.requests.HandleCoordinatorWarningRequest;
import com.dps.teknokent.dto.responses.CoordinatorWarningResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.CoordinatorWarningService;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** The coordinator home's warnings ("Yardıma ihtiyacı olanlar") and marking one as handled. */
@RestController
@RequestMapping("/api/coordinator/warnings")
@RequiredArgsConstructor
@Tag(name = "Coordinator warnings")
public class CoordinatorWarningController {

	private final CoordinatorWarningService coordinatorWarningService;

	@GetMapping
	public List<CoordinatorWarningResponse> list(@RequestParam(required = false) UUID actorId,
			@RequestParam(required = false) UUID programId) {
		return coordinatorWarningService.list(CurrentActor.resolve(actorId), programId);
	}

	@PostMapping("/handled")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void handle(@RequestParam(required = false) UUID actorId,
			@Valid @RequestBody HandleCoordinatorWarningRequest request) {
		coordinatorWarningService.handle(CurrentActor.resolve(actorId), request);
	}
}
