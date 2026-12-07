package com.dps.teknokent.controller;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.requests.IskurGroupTaskDoneRequest;
import com.dps.teknokent.dto.responses.IskurTeamGroupTasksResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.IskurGroupTaskService;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** Ekibim's "Koordinatörün bu haftaki görevleri": members read them, leaders mark them done for the team. */
@RestController
@RequestMapping("/api/iskur")
@RequiredArgsConstructor
@Tag(name = "İŞKUR tasks")
public class IskurGroupTaskController {

	private final IskurGroupTaskService groupTaskService;

	@GetMapping("/team/group-tasks")
	public IskurTeamGroupTasksResponse teamTasks(@RequestParam(required = false) UUID actorId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekStart) {
		return groupTaskService.teamTasks(CurrentActor.resolve(actorId), weekStart);
	}

	@PutMapping("/group-tasks/{taskId}/done")
	public IskurTeamGroupTasksResponse markDone(@PathVariable UUID taskId,
			@Valid @RequestBody IskurGroupTaskDoneRequest request) {
		return groupTaskService.markDone(CurrentActor.resolve(request.actorId()), taskId, request);
	}

	@DeleteMapping("/group-tasks/{taskId}/done")
	public IskurTeamGroupTasksResponse reopen(@PathVariable UUID taskId,
			@RequestParam(required = false) UUID actorId) {
		return groupTaskService.reopen(CurrentActor.resolve(actorId), taskId);
	}
}
