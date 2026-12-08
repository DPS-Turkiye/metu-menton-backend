package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.PeerSessionCancelCategory;

/**
 * The program's meetings that were called off and were to start between {@code from} and {@code to} (both inclusive),
 * latest first. Only the program's coordinators and admins read this, notes included.
 */
public record ProgramCancelledSessionsResponse(UUID programId, LocalDate from, LocalDate to, List<Row> sessions) {

	/**
	 * {@code menteeName} is the student who asked for the mentoring (a team's name for a team meeting). The cancel
	 * fields are null for a meeting cancelled before they were kept, or when an account was erased.
	 */
	public record Row(
			UUID meetingId,
			Instant scheduledAt,
			int durationMinutes,
			@Nullable String mentorName,
			@Nullable String menteeName,
			@Nullable Instant cancelledAt,
			@Nullable String cancelledByName,
			@Nullable PeerSessionCancelCategory category,
			@Nullable String note,
			boolean late) {
	}
}
