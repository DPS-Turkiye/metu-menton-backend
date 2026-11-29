package com.dps.teknokent.dto.requests;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

/** Which provisional placements become final: one team's, one unit's, or (neither given) the whole program's. */
public record IskurFinalizeRequest(
		@Nullable UUID actorId,
		UUID teamId,
		UUID unitId) {
}
