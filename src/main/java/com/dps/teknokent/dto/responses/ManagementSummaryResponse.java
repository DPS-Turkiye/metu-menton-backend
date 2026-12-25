package com.dps.teknokent.dto.responses;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.IskurSummaryAccess;
import com.dps.teknokent.domain.PeerTopicCategory;

/**
 * Yönetim özeti: a program's totals for a period and for the one before it. Totals only, so it can be passed on: no
 * names, e-mails, notes or ids of people. A null number was not known; 0 means there were none.
 *
 * @param previous the month before in the same program, or the finished semester before this one; null when there is
 *                 nothing to compare with
 */
public record ManagementSummaryResponse(Period period, @Nullable Period previous) {

	/**
	 * The numbers of one period in one program.
	 *
	 * @param countedTo   the last day counted: {@code to}, or today in a running period; null before it begins
	 * @param peer        null when the period lies outside the program's dates or has not begun
	 * @param iskurAccess why {@code iskur} may be missing
	 * @param iskur       null as {@code peer} is, and unless {@code iskurAccess} is AVAILABLE
	 */
	public record Period(
			UUID programId,
			String programName,
			LocalDate from,
			LocalDate to,
			@Nullable LocalDate countedTo,
			boolean running,
			@Nullable Peer peer,
			IskurSummaryAccess iskurAccess,
			@Nullable Iskur iskur) {
	}

	public record Peer(People people, int activeMatches, Sessions sessions, Rating rating, Attendance attendance) {
	}

	/**
	 * How many people took part, and in what way.
	 *
	 * @param enrolledStudents approved students today, peer mentors included; null when the period has no today in it
	 * @param activeStudents   students who asked for mentoring, had a held session, checked in or sent an İŞKUR log
	 */
	public record People(
			@Nullable Integer enrolledStudents,
			int activeStudents,
			int peerMentors,
			int mentorsWithSession,
			int newPeerMentors,
			int badgesEarned) {
	}

	/** {@code topics} lists every category and one without; their sessions and minutes add up to the held ones. */
	public record Sessions(int held, int heldMinutes, int cancelled, int noShow, int notMarked, List<Topic> topics) {
	}

	/** {@code category} is null for the sessions without a topic. */
	public record Topic(@Nullable PeerTopicCategory category, int sessions, int minutes) {
	}

	/** {@code average} (1 to 5) is null while too few sessions were rated to hide one person's answer. */
	public record Rating(@Nullable Double average, int ratedSessions, int heldSessions) {
	}

	/** {@code expected} and {@code rate} (percent) are null when who was expected is not known. */
	public record Attendance(int checkIns, @Nullable Integer expected, @Nullable Integer rate) {
	}

	/**
	 * The İŞKUR side, for the whole program.
	 *
	 * @param hours null until a week of a running period has finished
	 * @param logs  null when no weekly log was due
	 */
	public record Iskur(@Nullable TeamHours hours, @Nullable WeeklyLogs logs, List<TeamTasks> tasks) {
	}

	/**
	 * Team work logged against the target.
	 *
	 * @param countedTo               the last day of both numbers: the last finished week's Sunday in a running period
	 * @param targetMinutes           by today's work days; null when nobody has any set
	 * @param studentsWithoutWorkDays placed students with no work days set: their hours count, but they have no target
	 */
	public record TeamHours(LocalDate countedTo, int minutes, @Nullable Integer targetMinutes,
			int studentsWithoutWorkDays) {
	}

	public record WeeklyLogs(int expected, int sent, int approved) {
	}

	public record TeamTasks(String team, int done, int open, int overdue) {
	}
}
