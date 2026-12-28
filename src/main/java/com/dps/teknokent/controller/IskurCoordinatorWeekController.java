package com.dps.teknokent.controller;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.requests.IskurDayDecisionRequest;
import com.dps.teknokent.dto.requests.IskurReportFrequencyRequest;
import com.dps.teknokent.dto.requests.IskurWeekDecisionRequest;
import com.dps.teknokent.dto.responses.IskurLeaderQueueResponse;
import com.dps.teknokent.dto.responses.IskurLeaderWeekResponse;
import com.dps.teknokent.dto.responses.IskurReportFrequencyResponse;
import com.dps.teknokent.dto.responses.IskurWeekTrackingResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.IskurLeaderReviewService;
import com.dps.teknokent.service.IskurReportFrequencyService;
import com.dps.teknokent.service.IskurWeekTrackingService;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * The coordinators' side of the weekly logs: their review queue (the leaders' weeks and the weeks of members whose
 * team has no leader), any other sent week read-only, the tracking table of the İŞKUR tab, and how the program's team
 * members send their log.
 */
@RestController
@RequestMapping("/api/coordinator/programs/{programId}/iskur/weeks")
@RequiredArgsConstructor
@Tag(name = "İŞKUR weekly work")
public class IskurCoordinatorWeekController {

	private final IskurLeaderReviewService iskurLeaderReviewService;
	private final IskurWeekTrackingService iskurWeekTrackingService;
	private final IskurReportFrequencyService iskurReportFrequencyService;

	@GetMapping
	public IskurLeaderQueueResponse queue(@PathVariable UUID programId, @RequestParam(required = false) UUID actorId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekStart) {
		return iskurLeaderReviewService.coordinatorQueue(CurrentActor.resolve(actorId), programId, weekStart);
	}

	@GetMapping("/tracking")
	public IskurWeekTrackingResponse tracking(@PathVariable UUID programId,
			@RequestParam(required = false) UUID actorId) {
		return iskurWeekTrackingService.tracking(CurrentActor.resolve(actorId), programId);
	}

	@GetMapping("/frequency")
	public IskurReportFrequencyResponse frequency(@PathVariable UUID programId,
			@RequestParam(required = false) UUID actorId) {
		return iskurReportFrequencyService.frequency(CurrentActor.resolve(actorId), programId);
	}

	@PutMapping("/frequency")
	public IskurReportFrequencyResponse chooseFrequency(@PathVariable UUID programId,
			@Valid @RequestBody IskurReportFrequencyRequest request) {
		return iskurReportFrequencyService.choose(CurrentActor.resolve(request.actorId()), programId,
				request.frequency());
	}

	@GetMapping("/{weekId}")
	public IskurLeaderWeekResponse week(@PathVariable UUID programId, @PathVariable UUID weekId,
			@RequestParam(required = false) UUID actorId) {
		return iskurLeaderReviewService.coordinatorWeek(CurrentActor.resolve(actorId), programId, weekId);
	}

	@PostMapping("/{weekId}/decision")
	public IskurLeaderWeekResponse decide(@PathVariable UUID programId, @PathVariable UUID weekId,
			@Valid @RequestBody IskurWeekDecisionRequest request) {
		return iskurLeaderReviewService.coordinatorDecide(CurrentActor.resolve(request.actorId()), programId, weekId,
				request);
	}

	@PostMapping("/{weekId}/days/decision")
	public IskurLeaderWeekResponse decideDays(@PathVariable UUID programId, @PathVariable UUID weekId,
			@Valid @RequestBody IskurDayDecisionRequest request) {
		return iskurLeaderReviewService.coordinatorDecideDays(CurrentActor.resolve(request.actorId()), programId,
				weekId, request);
	}
}
