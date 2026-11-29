package com.dps.teknokent.dto.requests;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.NotNull;

public record ShareDocumentRequest(
		@Nullable UUID actorId,
		@NotNull UUID mentorId) {
}
