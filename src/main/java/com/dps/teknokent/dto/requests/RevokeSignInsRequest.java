package com.dps.teknokent.dto.requests;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

public record RevokeSignInsRequest(@Nullable UUID actorId) {
}
