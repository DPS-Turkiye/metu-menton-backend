package com.dps.teknokent.dto.requests;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.Size;

/** A team leader's "Tamamlandı" on a coordinator's task, with the team's output as a link or a short note. */
public record IskurGroupTaskDoneRequest(
		@Nullable UUID actorId,
		@Size(max = 500) String outputLink,
		@Size(max = 500) String outputNote) {
}
