package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record ScheduleMentorshipRequest(
		// Ignored: the caller is always the signed-in account. Still accepted while clients send it.
		UUID requesterId,
		@NotNull UUID slotId) {
}
