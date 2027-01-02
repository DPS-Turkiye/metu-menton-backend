package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.DocumentKind;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramLifecycle;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;

/**
 * A program as its coordinator sees it: the list card, and with {@link Detail} the overview tab. The detail's
 * {@code pendingApprovalCount} is the Onaylar tab's badge; {@code counts} are a peer or Office Hours program's own.
 */
public record CoordinatorProgramResponse(
		UUID id,
		String name,
		ProgramStatus status,
		ProgramLifecycle lifecycle,
		ProgramType type,
		String description,
		LocalDate startDate,
		LocalDate endDate,
		UUID coordinatorId,
		@Nullable String coordinatorName,
		int teamCount,
		int mentorCount,
		int pendingMentorCount,
		int activeMentorshipCount,
		int riskyMentorshipCount,
		int awaitingMatchCount,
		@Nullable Integer oldestAwaitingMatchDays,
		@Nullable ProgramPhaseResponse currentPhase,
		List<ProgramPhaseResponse> phases,
		@Nullable Integer currentWeek,
		@Nullable Integer totalWeeks,
		ProgramCountsResponse counts,
		/* What the program runs; empty for a startup mentoring program. */
		List<ProgramFeature> features,
		/* The features the caller may open here: all of them for the admin. */
		List<ProgramFeature> myFeatures) {

	public record Detail(
			CoordinatorProgramResponse program,
			Rules rules,
			Health health,
			List<AwaitingTeam> awaitingTeams,
			List<ProgramEventResponse> upcomingEvents,
			TeamDistribution teams,
			MentorDistribution mentors,
			List<CoordinatorRef> coordinators,
			int missingNoteMeetings,
			@Nullable Syllabus syllabus,
			int pendingApprovalCount,
			@Nullable PeerDetail peer) {
	}

	/**
	 * A running peer program's Genel bakış, by the coordinator home's rules; null for any other program or a
	 * coordinator who does not run its peer mentoring. Health splits {@code activeMatches} into {@code onTrack},
	 * {@code unscheduledNotStale} and {@code stale}. Peer mentors are the program's accepted pool, split by whether
	 * they hold an active match. {@code nextReportDue} is the weekly reports' next Monday 23:59. The last three counts
	 * are the coordinator home's lists: {@code unscheduled} counts every match without a session three days after
	 * acceptance, stale ones too, so it is not part of the health split; {@code waitingRequests} counts requests the
	 * mentor left unanswered for three days, where {@code studentsWaiting} counts every student with one open.
	 * {@code requestsOpen}: whether students may send requests; null in an İŞKUR program, which has no such switch.
	 */
	public record PeerDetail(
			int activeMatches,
			int onTrack,
			int unscheduledNotStale,
			int stale,
			int studentsMatched,
			int studentsWaiting,
			int mentorsWithMatches,
			int mentorsWithoutMatches,
			int reportsToReview,
			int unscheduled,
			int waitingRequests,
			Instant nextReportDue,
			@Nullable Boolean requestsOpen) {
	}

	/**
	 * The file the plan was read from: a weekly program, or an older syllabus ({@code kind} tells which); null when
	 * there is none.
	 */
	public record Syllabus(UUID id, String filename, long sizeBytes, Instant uploadedAt, DocumentKind kind) {
	}

	/**
	 * {@code owner} is the coordinator who created the program; the others were added to it. {@code features}: what
	 * they run here; the owner, and every coordinator of a program from before semesters, runs all of it.
	 */
	public record CoordinatorRef(UUID id, String fullName, boolean owner, List<ProgramFeature> features) {
	}

	public record Rules(
			int meetingFrequencyDays,
			int staleAfterDays,
			boolean meetingNoteRequired,
			boolean autoMatchSuggestions,
			int defaultMentorCapacity,
			int communicationGapDays,
			int bottleneckFlagDays,
			String eligibleEmailDomain,
			boolean rosterOnly,
			boolean individualMentees,
			int inactiveAfterDays,
			int iskurHoursMinPercent,
			int unansweredMessageDays) {
	}

	/** Active mentorships by how recently the team met its mentor; see CoordinatorProgramService#classify. */
	public record Health(int healthy, int followUp, int risky, List<TopicCount> riskyTopics) {
	}

	public record TopicCount(String title, int teams) {
	}

	public record AwaitingTeam(UUID organizationId, String name, int waitingDays) {
	}

	public record TeamDistribution(int mentored, int awaitingMatch) {
	}

	public record MentorDistribution(int withCapacity, int full, int idle, int pending) {
	}
}
