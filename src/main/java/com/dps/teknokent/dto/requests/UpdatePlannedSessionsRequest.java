package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** How many sessions the mentor plans for an accepted request; null clears the plan. */
public record UpdatePlannedSessionsRequest(
		// Ignored: the caller is always the signed-in account. Still accepted while clients send it.
		UUID mentorId,
		@Min(1) @Max(52) Integer plannedSessionCount) {
}
