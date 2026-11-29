package com.dps.teknokent.dto.requests;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

/** The file is uploaded through /api/documents first; this links it to the Ödev. */
public record SubmitProcessAssignmentRequest(
		@Nullable UUID actorId,
		UUID documentId) {
}
