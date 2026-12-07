package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** A placed intern asks the coordinators for another number of work days a week (1, 2 or 3 day equivalents). */
public record IskurDayCountRequest(UUID actorId, @NotNull @Min(1) @Max(3) Integer weeklyDays) {
}
