package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateMeetingTodoRequest(
		// The meeting's startup; a signed-in caller may leave it out.
		UUID organizationId,
		// Ignored: the caller is always the signed-in account. Still accepted while clients send it.
		UUID userId,
		@NotBlank @Size(max = 1000) String title) {
}
