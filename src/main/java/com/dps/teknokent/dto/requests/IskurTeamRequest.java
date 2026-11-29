package com.dps.teknokent.dto.requests;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record IskurTeamRequest(
		@Nullable UUID actorId,
		@NotBlank @Size(max = 80) String name) {
}
