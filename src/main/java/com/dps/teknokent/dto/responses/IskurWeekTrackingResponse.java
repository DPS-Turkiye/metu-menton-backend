package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.IskurTeamRole;
import com.dps.teknokent.domain.IskurWeekReviewerKind;
import com.dps.teknokent.domain.IskurWeekTrackingState;

/**
 * The coordinators' weekly-log table on the İŞKUR tab: every placed intern with this week and last week, and the
 * sent weeks from before that still wait for a decision. Status and dates only: the lines stay on the week page.
 * {@code waitDays} is how long a sent week may wait before it counts as late.
 */
public record IskurWeekTrackingResponse(
		LocalDate thisWeek,
		LocalDate lastWeek,
		int waitDays,
		List<Team> teams,
		List<Person> leaders,
		List<Row> rows,
		List<OlderWeek> olderWaiting) {

	public record Team(UUID id, String name) {
	}

	public record Person(UUID userId, String fullName) {
	}

	/** {@code reviewers} names the leaders who review the intern's week; empty when the coordinators do. */
	public record Row(
			UUID userId,
			String fullName,
			UUID teamId,
			IskurTeamRole role,
			IskurWeekReviewerKind reviewerKind,
			List<Person> reviewers,
			Week thisWeek,
			Week lastWeek) {
	}

	/**
	 * One week of one intern. {@code weekId} is set once the week was sent, so it can be opened read-only;
	 * {@code waitingDays} counts whole days since it was sent while it waits; {@code decidedBy} is who decided it.
	 * In a "daily" program all of it comes from the days: the most pressing state, the longest wait, the latest
	 * decision. {@code days} is null in a "weekly" program.
	 */
	public record Week(
			IskurWeekTrackingState state,
			@Nullable UUID weekId,
			@Nullable Instant submittedAt,
			int waitingDays,
			@Nullable Person decidedBy,
			@Nullable Instant decidedAt,
			boolean objected,
			@Nullable IskurDayCounts days) {
	}

	public record OlderWeek(UUID weekId, UUID userId, String fullName, LocalDate weekStart, Instant submittedAt,
			int waitingDays, IskurWeekReviewerKind reviewerKind, List<Person> reviewers) {
	}
}
