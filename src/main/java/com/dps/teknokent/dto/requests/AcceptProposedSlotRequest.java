package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AcceptProposedSlotRequest(
		// Ignored: the caller is always the signed-in account. Still accepted while clients send it.
		UUID requesterId,
		@NotBlank @Size(max = 32) String selectedSlot) {
}
