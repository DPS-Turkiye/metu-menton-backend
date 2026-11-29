package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

/**
 * Award the program's gate badge to {@code userId}; {@code actorId} is ignored: the caller is the signed-in account.
 */
public record AwardBadgeRequest(UUID actorId, @NotNull UUID userId) {
}
