package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateMeetingNoteRequest(
		// The meeting's startup; a signed-in caller may leave it out.
		UUID organizationId,
		// Ignored: the caller is always the signed-in account. Still accepted while clients send it.
		UUID userId,
		@NotNull @Size(max = 200000) String content) {
}
