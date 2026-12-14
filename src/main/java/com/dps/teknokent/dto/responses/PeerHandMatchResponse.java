package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.UUID;

/** The match a coordinator made, and the time proposed for its first session. */
public record PeerHandMatchResponse(UUID requestId, UUID proposalId, Instant proposedAt) {
}
