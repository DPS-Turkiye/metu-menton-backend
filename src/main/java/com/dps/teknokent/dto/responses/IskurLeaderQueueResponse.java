package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.IskurWeekStatus;

/** "Haftalık kayıtlar" / "Sıradaki kayıtlar" (4.1): the people whose week the leader reviews, for one week. */
public record IskurLeaderQueueResponse(LocalDate weekStart, List<Row> people) {

	/**
	 * {@code weekId} and {@code status} are null for someone who has saved nothing this week. In a "daily" program the
	 * status and the minutes come from the days: the most pressing state, and the approved time. {@code days} is null
	 * in a "weekly" program. {@code missedDays} names the days {@code days} counts as missed, since a week with nothing
	 * sent does not open.
	 */
	public record Row(UUID userId, String fullName, @Nullable UUID weekId, @Nullable IskurWeekStatus status,
			@Nullable Instant submittedAt, int teamMinutes, int mentoringMinutes,
			@Nullable IskurDayCounts days, List<LocalDate> missedDays) {
	}
}
