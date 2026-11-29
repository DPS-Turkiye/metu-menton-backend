package com.dps.teknokent.dto.requests;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.StartupStage;

import jakarta.validation.constraints.NotNull;

public record UpdateStartupStageRequest(
		@Nullable UUID actorId,
		@NotNull StartupStage stage) {
}
