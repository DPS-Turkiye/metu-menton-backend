package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerSessionState;
import com.dps.teknokent.domain.PeerTopicCategory;

/**
 * The program's peer sessions starting between {@code from} and {@code to} (both inclusive days in the app's time
 * zone), latest first, one row per session. Only the program's coordinators and admins read it. No free text of either
 * student is in it: the request's summary and the meeting report stay with their owners.
 *
 * <p>{@code mentors} and {@code mentees}: everyone in a session of these days, by name, whatever the other filters,
 * so the screen can offer them as filters.
 */
public record ProgramPeerSessionsResponse(
		UUID programId,
		LocalDate from,
		LocalDate to,
		PageResponse<Row> sessions,
		List<Person> mentors,
		List<Person> mentees) {

	/**
	 * {@code rating}: the mentee's score for the session, 1–5 to one decimal; null until they rate it.
	 * {@code mentor} is null when that account was erased.
	 */
	public record Row(
			UUID meetingId,
			Instant scheduledAt,
			int durationMinutes,
			@Nullable PeerMeetingFormat format,
			@Nullable PeerTopicCategory category,
			@Nullable Person mentor,
			Person mentee,
			PeerSessionState state,
			@Nullable Double rating) {
	}

	public record Person(UUID id, String name) {
	}
}
