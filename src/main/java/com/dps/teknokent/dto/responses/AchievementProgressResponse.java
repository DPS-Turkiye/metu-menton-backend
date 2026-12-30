package com.dps.teknokent.dto.responses;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.BadgeCode;

/**
 * One achievement badge as its holder sees it: earned or not, and how far along they are. {@code current} and
 * {@code target} count sessions or minutes depending on the badge. A badge earned from ratings is not listed
 * ({@link BadgeCode#hidden()}).
 */
public record AchievementProgressResponse(BadgeCode code, boolean earned, @Nullable Instant awardedAt, int current,
		int target) {
}
