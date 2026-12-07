package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.IskurGroupTaskScope;
import com.dps.teknokent.domain.IskurTaskKind;

/**
 * The coordinator's tasks of one week, each with where every team it reaches stands. {@code editable} is false for a
 * past week, which is kept as a record.
 */
public record IskurGroupTasksResponse(LocalDate weekStart, boolean editable, List<Task> tasks) {

	public record Task(
			UUID id,
			IskurGroupTaskScope scope,
			UUID unitId,
			String unitName,
			@Nullable UUID teamId,
			@Nullable String teamName,
			String title,
			IskurTaskKind kind,
			@Nullable Integer estimatedMinutes,
			@Nullable LocalDate dueDate,
			boolean needsOutput,
			@Nullable String description,
			@Nullable String createdByName,
			List<TeamProgress> teams) {
	}

	/** One team's "Tamamlandı" (or not yet) and how many person tasks its leaders made from the task. */
	public record TeamProgress(
			UUID teamId,
			String teamName,
			boolean done,
			@Nullable Instant completedAt,
			@Nullable String completedByName,
			@Nullable String outputLink,
			@Nullable String outputNote,
			int personTaskCount) {
	}
}
