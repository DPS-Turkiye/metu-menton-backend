package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.UUID;

/** The latest time something happened for one account, from a grouped query. */
public record UserMoment(UUID userId, Instant at) {
}
