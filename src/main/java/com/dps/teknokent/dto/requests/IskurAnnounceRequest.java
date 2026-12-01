package com.dps.teknokent.dto.requests;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

/** Whose team is announced: one team's interns, one unit's, or (neither given) the whole program's. */
public record IskurAnnounceRequest(
		@Nullable UUID actorId,
		UUID teamId,
		UUID unitId) {
}
