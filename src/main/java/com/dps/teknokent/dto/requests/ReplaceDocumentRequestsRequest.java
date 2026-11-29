package com.dps.teknokent.dto.requests;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ReplaceDocumentRequestsRequest(
		@Nullable UUID actorId,
		List<@NotBlank @Size(max = 500) String> titles,
		LocalDate dueDate) {
}
