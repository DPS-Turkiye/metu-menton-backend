package com.dps.teknokent.dto.responses;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.BadgeCode;

/**
 * One achievement badge as its holder sees it: earned or not, and how far along they are. {@code current} and
 * {@code target} count sessions, minutes or feedback depending on the badge. {@code WELL_RATED} also needs a high
 * average, which is left out on purpose: ratings are for the program's coordinators and admins, not the mentor.
 */
public record AchievementProgressResponse(BadgeCode code, boolean earned, @Nullable Instant awardedAt, int current,
		int target) {
}
