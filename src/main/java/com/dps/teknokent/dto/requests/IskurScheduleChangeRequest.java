package com.dps.teknokent.dto.requests;

import java.util.List;
import java.util.UUID;

import com.dps.teknokent.dto.requests.IskurOnboardingRequest.Range;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** A placed intern's new day and hour distribution; the weekly total stays the placement's. */
public record IskurScheduleChangeRequest(UUID actorId,
		@NotNull @Size(min = 1, max = 28) List<@Valid @NotNull Range> schedule) {
}
