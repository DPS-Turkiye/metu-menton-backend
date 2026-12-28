package com.dps.teknokent.dto.requests;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.IskurReportFrequency;

import jakarta.validation.constraints.NotNull;

/** The coordinator's choice for the program; it starts on the next Monday. */
public record IskurReportFrequencyRequest(@Nullable UUID actorId, @NotNull IskurReportFrequency frequency) {
}
