package com.dps.teknokent.dto.requests;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** An intern's team change request: a short reason for the coordinator. */
public record IskurTeamChangeAskRequest(
		@Nullable UUID actorId,
		@NotBlank @Size(max = 500) String reason) {
}
