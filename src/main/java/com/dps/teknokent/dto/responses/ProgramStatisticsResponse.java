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

	/**
	 * Program-wide totals. The people are today's participants; the requests and sessions are everything that
	 * happened in the program, those of people who have since left included, so they can be more than the rows add
	 * up to. Session counts take each session once across mentor and mentee. A coordinator's hand match counts in
	 * {@code requestsHandMatched}, not as a request sent.
	 */
	public record Summary(
			int totalParticipants,
			int studentCount,
			int peerMentorCount,
			int requestsSent,
			int requestsAccepted,
			int requestsDeclined,
			int requestsOpen,
			int requestsHandMatched,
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
			MentoringActivity mentoring,
			@Nullable Instant lastSessionAt,
			@Nullable MentorLoad mentorLoad) {
	}

	/**
	 * Mentorship requests sent by the participant inside this program. {@code accepted} includes {@code CANCELLED}
	 * requests (an accepted peer mentoring that ended later), whereas {@code WITHDRAWN} requests count only in
	 * {@code sent}. A match a coordinator made for the participant by hand was never sent by them: it counts only in
	 * {@code handMatched}, ended or not.
	 */
	public record RequestCounts(int sent, int accepted, int declined, int open, int handMatched) {
	}

	/**
	 * Sessions the participant took part in inside this program; {@code held} and {@code minutes} use the same
	 * mentor-confirmed slot rules as {@code /sessions}, {@code scheduled} counts only sessions still to come, and
	 * {@code cancelled} counts one per cancelled meeting, as {@code /cancelled-sessions} lists them.
	 */
	public record SessionCounts(int scheduled, int held, int cancelled, int minutes) {
	}

	/**
	 * Booked sessions split by the participant's side, for finding who is not taking or giving mentoring. Unlike
	 * {@link SessionCounts}, every session that was booked counts, held, still to come or past and not yet marked;
	 * cancelled sessions and sessions marked "Gelmedi" do not. One per start time on each side.
	 */
	public record MentoringActivity(int sessionsTaken, int sessionsGiven) {
	}

	/** Peer-mentor load inside this program: distinct active mentees, optional capacity, and waiting requests. */
	public record MentorLoad(
			int activeMentees,
			@Nullable Integer menteeCapacity,
			int openIncomingRequests,
			boolean acceptingRequests) {
	}
}
