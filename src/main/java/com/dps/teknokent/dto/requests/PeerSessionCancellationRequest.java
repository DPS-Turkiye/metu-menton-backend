package com.dps.teknokent.dto.requests;

import com.dps.teknokent.domain.PeerSessionCancelCategory;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Cancelling one peer session: a reason category is required, the note is optional. The other student hears the
 * category; the note is kept for the program's coordinators and admins.
 */
public record PeerSessionCancellationRequest(@NotNull PeerSessionCancelCategory category,
		@Size(max = 500) String note) {
}
