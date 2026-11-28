package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.Size;

public record UpdateMeetingTodoRequest(
		// The meeting's startup; a signed-in caller may leave it out.
		UUID organizationId,
		@Size(max = 1000) String title,
		Boolean done) {
}
