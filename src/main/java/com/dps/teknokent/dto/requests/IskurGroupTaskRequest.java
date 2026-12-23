package com.dps.teknokent.dto.requests;

import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.IskurGroupTaskScope;
import com.dps.teknokent.domain.IskurTaskKind;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A coordinator's task of the week for a unit or a team. {@code targetId} is the unit or the team, as {@code scope}
 * says. The target and the week are fixed once the task exists; an edit that changes them is refused. The estimate is a
 * per-person guide in half-hour steps, like "Görev ata", and the due date falls within the week.
 */
public record IskurGroupTaskRequest(
		@Nullable UUID actorId,
		@NotNull IskurGroupTaskScope scope,
		@NotNull UUID targetId,
		@NotNull LocalDate weekStart,
		@NotBlank @Size(max = 200) String title,
		@NotNull IskurTaskKind kind,
		@Min(60) @Max(1350) Integer estimatedMinutes,
		LocalDate dueDate,
		boolean needsOutput,
		@Size(max = 1000) String description) {
}
