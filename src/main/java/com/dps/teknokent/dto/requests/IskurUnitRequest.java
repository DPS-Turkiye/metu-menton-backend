package com.dps.teknokent.dto.requests;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** A unit's name and its unit coordinator; a null coordinator leaves the unit without one. */
public record IskurUnitRequest(
		@Nullable UUID actorId,
		@NotBlank @Size(max = 80) String name,
		UUID coordinatorId) {
}
