package com.dps.teknokent.dto.requests;

import java.util.UUID;

/** {@code actorId} is ignored: the caller is always the signed-in account. */
public record CreateTranscriptUploadRequest(UUID actorId) {
}
