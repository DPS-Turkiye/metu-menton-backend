package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.IskurGroupTaskScope;
import com.dps.teknokent.domain.IskurTaskKind;

/**
 * Ekibim's "Koordinatörün bu haftaki görevleri": the coordinator's tasks of the week for the caller's team and unit,
 * with where their own team stands. Leaders may mark a task done for the team and turn it into person tasks; members
 * only read.
 */
public record IskurTeamGroupTasksResponse(LocalDate weekStart, boolean canManage, List<Task> tasks) {

	public record Task(
			UUID id,
			IskurGroupTaskScope scope,
			String title,
			IskurTaskKind kind,
			@Nullable Integer estimatedMinutes,
			@Nullable LocalDate dueDate,
			boolean needsOutput,
			@Nullable String description,
			@Nullable String createdByName,
			boolean done,
			@Nullable Instant completedAt,
			@Nullable String completedByName,
			@Nullable String outputLink,
			@Nullable String outputNote,
			int personTaskCount) {
	}
}
