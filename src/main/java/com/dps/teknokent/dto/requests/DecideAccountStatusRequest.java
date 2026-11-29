package com.dps.teknokent.dto.requests;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.UserAccountStatus;

import jakarta.validation.constraints.NotNull;

public record DecideAccountStatusRequest(
		@Nullable UUID actorId,
		@NotNull UserAccountStatus status) {
}
