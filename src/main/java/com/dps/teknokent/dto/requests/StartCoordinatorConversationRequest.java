package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

/**
 * Exactly one of {@code organizationId} (a team), {@code mentorId} or {@code studentId} (a student of the program,
 * written
 * to through their personal team).
 */
public record StartCoordinatorConversationRequest(
		UUID actorId,
		@NotNull UUID programId,
		UUID organizationId,
		UUID mentorId,
		UUID studentId) {
}
