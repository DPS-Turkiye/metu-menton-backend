package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.CoordinatorAgendaKind;

/** The coordinator's Takvim for a date range: mentorship meetings, program events and deadlines. */
public record CoordinatorCalendarResponse(
		LocalDate from,
		LocalDate to,
		List<Item> items,
		List<Conflict> conflicts,
		Summary summary,
		int recordingCapacity) {

	/**
	 * {@code id} is the meeting's id for MEETING and the program event's id otherwise.
	 * {@code recordingLoad}: most meeting rooms the transcript bot records at once during a MEETING, platform-wide.
	 * {@code peer}: a peer session; then {@code organizationName} is the mentee and there is no mentorship.
	 */
	public record Item(
			UUID id,
			CoordinatorAgendaKind kind,
			String title,
			Instant startsAt,
			Instant endsAt,
			UUID programId,
			@Nullable String programName,
			@Nullable UUID mentorshipId,
			@Nullable UUID mentorId,
			@Nullable String mentorName,
			@Nullable UUID organizationId,
			@Nullable String organizationName,
			@Nullable String topic,
			@Nullable Integer sequence,
			@Nullable String meetLink,
			@Nullable String description,
			boolean conflict,
			@Nullable Integer recordingLoad,
			boolean peer) {
	}

	/** Meetings of one mentor that overlap in time. */
	public record Conflict(UUID mentorId, String mentorName, List<UUID> meetingIds) {
	}

	/** {@code unscheduledRisky}: risky mentorships with no meeting booked at all, whatever the range. */
	public record Summary(int meetings, int events, int deadlines, int unscheduledRisky) {
	}
}
