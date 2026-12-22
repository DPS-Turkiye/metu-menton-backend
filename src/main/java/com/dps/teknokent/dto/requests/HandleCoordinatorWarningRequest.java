package com.dps.teknokent.dto.requests;

import java.util.UUID;

import com.dps.teknokent.domain.CoordinatorWarningKind;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Which warning to mark as handled: its program, kind and subject, as the warnings list gave them. */
public record HandleCoordinatorWarningRequest(
		@NotNull UUID programId,
		@NotNull CoordinatorWarningKind kind,
		@NotBlank @Size(max = 120) String subjectKey) {
}
