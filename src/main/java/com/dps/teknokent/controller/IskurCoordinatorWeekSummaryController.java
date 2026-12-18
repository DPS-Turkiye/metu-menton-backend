package com.dps.teknokent.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.responses.IskurWeekSummaryResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.IskurWeekTrackingService;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

/** The coordinator home's İŞKUR box: unsent and long-waiting weekly logs, per program the caller runs. */
@RestController
@RequestMapping("/api/coordinator/iskur/weeks/summary")
@RequiredArgsConstructor
@Tag(name = "İŞKUR weekly work")
public class IskurCoordinatorWeekSummaryController {

	private final IskurWeekTrackingService iskurWeekTrackingService;

	@GetMapping
	public List<IskurWeekSummaryResponse> summary(@RequestParam(required = false) UUID actorId,
			@RequestParam(required = false) UUID programId) {
		return iskurWeekTrackingService.summary(CurrentActor.resolve(actorId), programId);
	}
}
