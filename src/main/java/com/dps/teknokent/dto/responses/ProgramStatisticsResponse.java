package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.ProgramParticipantRole;

/**
 * Enrolled participants of a peer-mentoring program and what each person has done in Menton:
 * requests, sessions (scheduled, held, cancelled), held minutes, last held session and peer-mentor load.
 */
public record ProgramStatisticsResponse(
		UUID programId,
		Summary summary,
		List<ParticipantRow> participants) {

	/** Program-wide totals; session counts deduplicate each session once across mentor and mentee. */
	public record Summary(
			int totalParticipants,
			int studentCount,
			int peerMentorCount,
			int requestsSent,
			int requestsAccepted,
			int requestsDeclined,
			int requestsOpen,
			int sessionsScheduled,
			int sessionsHeld,
			int sessionsCancelled,
			int totalMinutes) {
	}

	/** One enrolled student or peer mentor of the program. */
	public record ParticipantRow(
			UUID userId,
			String fullName,
			String email,
			@Nullable String department,
			ProgramParticipantRole role,
			RequestCounts requests,
			SessionCounts sessions,
			@Nullable Instant lastSessionAt,
			@Nullable MentorLoad mentorLoad) {
	}

	/**
	 * Mentorship requests sent by the participant inside this program. {@code accepted} includes {@code CANCELLED}
	 * requests (an accepted peer mentoring that ended later), whereas {@code WITHDRAWN} requests count only in
	 * {@code sent}.
	 */
	public record RequestCounts(int sent, int accepted, int declined, int open) {
	}

	/**
	 * Sessions the participant took part in inside this program; {@code scheduled}, {@code held} and {@code minutes}
	 * use the same mentor-confirmed slot rules as {@code /sessions}, and {@code cancelled} counts one per cancelled
	 * meeting, as {@code /cancelled-sessions} lists them.
	 */
	public record SessionCounts(int scheduled, int held, int cancelled, int minutes) {
	}

	/** Peer-mentor load inside this program: distinct active mentees, optional capacity, and waiting requests. */
	public record MentorLoad(
			int activeMentees,
			@Nullable Integer menteeCapacity,
			int openIncomingRequests,
			boolean acceptingRequests) {
	}
}
