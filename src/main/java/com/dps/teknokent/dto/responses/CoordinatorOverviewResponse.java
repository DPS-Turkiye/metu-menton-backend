package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.CoordinatorAgendaKind;
import com.dps.teknokent.domain.ProgramLifecycle;

/** The coordinator home: headline metrics, this week's agenda and what needs a decision. */
public record CoordinatorOverviewResponse(
		List<ProgramOption> programs,
		Metrics metrics,
		@Nullable NextMeeting nextMeeting,
		List<AgendaItem> agenda,
		Actions actions) {

	public record ProgramOption(UUID id, String name, ProgramLifecycle lifecycle) {
	}

	/**
	 * {@code slowMentors}: mentors holding a request unanswered for more than three days, the design's
	 * "katılım / iletişim problemi, mentor kaynaklı".
	 */
	public record Metrics(
			int activeMentorships,
			int mentoredTeams,
			int activeMentors,
			int staleMentorships,
			int overdueActions,
			int openBottlenecks,
			int slowMentors) {
	}

	/**
	 * {@code peer}: a peer-mentoring session, whose other side is the mentee, named in {@code organizationName}, and
	 * not a team.
	 */
	public record NextMeeting(
			UUID meetingId,
			String title,
			Instant scheduledAt,
			Integer durationMinutes,
			String meetLink,
			int sequence,
			UUID mentorId,
			String mentorName,
			String mentorTitle,
			UUID organizationId,
			String organizationName,
			@Nullable String founderName,
			boolean peer) {
	}

	/** {@code allDay} for action-item due dates, which have no time. */
	public record AgendaItem(
			CoordinatorAgendaKind kind,
			String title,
			@Nullable String subtitle,
			Instant at,
			boolean allDay) {
	}

	/**
	 * The last three are peer mentoring's: weekly summaries waiting for review, matches with no session booked a few
	 * days after their acceptance, and requests their mentor has not answered for a few days.
	 */
	public record Actions(
			List<PendingMentor> pendingMentors,
			List<AwaitingTeam> awaitingTeams,
			List<MissingNote> missingNotes,
			List<ReportToReview> reportsToReview,
			List<PeerWait> unscheduledMatches,
			List<PeerWait> waitingRequests) {
	}

	public record PendingMentor(UUID mentorId, String mentorName, UUID programId, String programName, int waitingDays) {
	}

	public record AwaitingTeam(
			UUID organizationId,
			String name,
			UUID programId,
			String programName,
			int waitingDays) {
	}

	public record MissingNote(UUID meetingId, Instant scheduledAt, String mentorName, String organizationName) {
	}

	public record ReportToReview(
			UUID reportId,
			UUID programId,
			String programName,
			String mentorName,
			LocalDate weekStart,
			int waitingDays) {
	}

	/** A peer request or match and how many days it has waited. */
	public record PeerWait(
			UUID requestId,
			UUID programId,
			String programName,
			String mentorName,
			String menteeName,
			int waitingDays) {
	}
}
