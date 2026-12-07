package com.dps.teknokent.controller;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.requests.IskurGroupTaskCopyRequest;
import com.dps.teknokent.dto.requests.IskurGroupTaskRequest;
import com.dps.teknokent.dto.responses.IskurGroupTasksResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.IskurGroupTaskService;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** The coordinator's tasks of the week for a unit or a team, on the İŞKUR workspace. */
@RestController
@RequestMapping("/api/coordinator/programs/{programId}/iskur/group-tasks")
@RequiredArgsConstructor
@Tag(name = "İŞKUR tasks")
public class IskurCoordinatorGroupTaskController {

	private final IskurGroupTaskService groupTaskService;

	@GetMapping
	public IskurGroupTasksResponse list(@PathVariable UUID programId, @RequestParam(required = false) UUID actorId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekStart) {
		return groupTaskService.list(CurrentActor.resolve(actorId), programId, weekStart);
	}

	@PostMapping
	public IskurGroupTasksResponse create(@PathVariable UUID programId,
			@Valid @RequestBody IskurGroupTaskRequest request) {
		return groupTaskService.create(CurrentActor.resolve(request.actorId()), programId, request);
	}

	@PutMapping("/{taskId}")
	public IskurGroupTasksResponse edit(@PathVariable UUID programId, @PathVariable UUID taskId,
			@Valid @RequestBody IskurGroupTaskRequest request) {
		return groupTaskService.edit(CurrentActor.resolve(request.actorId()), programId, taskId, request);
	}

	@DeleteMapping("/{taskId}")
	public IskurGroupTasksResponse delete(@PathVariable UUID programId, @PathVariable UUID taskId,
			@RequestParam(required = false) UUID actorId) {
		return groupTaskService.delete(CurrentActor.resolve(actorId), programId, taskId);
	}

	@PostMapping("/copy-previous-week")
	public IskurGroupTasksResponse copyPreviousWeek(@PathVariable UUID programId,
			@Valid @RequestBody IskurGroupTaskCopyRequest request) {
		return groupTaskService.copyPreviousWeek(CurrentActor.resolve(request.actorId()), programId,
				request.weekStart());
	}
}
