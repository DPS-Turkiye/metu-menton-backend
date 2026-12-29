package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.IskurReportFrequency;
import com.dps.teknokent.domain.IskurTaskKind;
import com.dps.teknokent.domain.IskurTaskStatus;
import com.dps.teknokent.domain.IskurWeekDecision;
import com.dps.teknokent.domain.IskurWeekEventKind;
import com.dps.teknokent.domain.IskurWeekStatus;
import com.dps.teknokent.domain.IskurWorkEntryKind;

/**
 * An intern's own week (Bu Haftam 1.1, Çalışma kaydı 3.1/3.2): the split, what is logged on each side, the lines of
 * the log, the week's tasks, the support pool, and where the week stands with the leader. {@code weekId} is null
 * until something is saved; the status is DRAFT then.
 * <p>
 * {@code days} is empty in a "weekly" program. In a "daily" one the week itself is never sent, so its status stays
 * DRAFT, and {@code approvedTotals} (null otherwise) is what counts: the approved days.
 */
public record IskurWeekResponse(
		LocalDate weekStart,
		@Nullable UUID weekId,
		IskurWeekStatus status,
		boolean editable,
		boolean canSubmit,
		@Nullable Instant submittedAt,
		@Nullable Decision decision,
		@Nullable Objection objection,
		@Nullable Person reviewer,
		@Nullable Split split,
		Totals totals,
		Mentoring mentoring,
		boolean needsSupportActivity,
		List<Entry> entries,
		List<Task> tasks,
		List<SupportOption> supportActivities,
		List<HistoryEvent> history,
		IskurReportFrequency frequency,
		IskurReportFrequencyResponse.@Nullable Upcoming upcomingFrequency,
		List<WorkDay> days,
		@Nullable Totals approvedTotals) {

	public record Person(UUID userId, String fullName) {
	}

	/** The week's targets; null while the intern's work days are not set. */
	public record Split(int totalMinutes, int mentoringMinutes, int teamMinutes) {
	}

	/** Logged so far: team lines, and mentoring (meetings, other mentoring work and support lines). */
	public record Totals(int teamMinutes, int mentoringMinutes) {
	}

	public record Mentoring(int meetingCount, int meetingMinutes, int activityMinutes, int supportMinutes,
			int reportsSubmitted, int reportsDue, boolean meetingsAhead, List<MentoringDay> days) {
	}

	/** One day's meetings and other mentoring work, Monday to Sunday; its support lines are in {@code entries}. */
	public record MentoringDay(LocalDate date, int minutes) {
	}

	public record Entry(UUID id, LocalDate date, IskurWorkEntryKind kind, @Nullable UUID taskId,
			@Nullable UUID supportActivityId, String title, int minutes, @Nullable String output,
			@Nullable String note) {
	}

	public record Task(UUID id, String title, IskurTaskKind kind, int estimatedMinutes, LocalDate dueDate,
			IskurTaskStatus status, boolean needsOutput, @Nullable Integer actualMinutes) {
	}

	public record SupportOption(UUID id, String title, @Nullable String description) {
	}

	public record Decision(IskurWeekDecision decision, @Nullable String reason, boolean timeMatchesWork,
			boolean effortDocumented, boolean outputsSufficient, Instant decidedAt, @Nullable Person decidedBy) {
	}

	public record Objection(String text, Instant at) {
	}

	/**
	 * A day with logged work, or already sent. {@code status} is null until it is sent; {@code missed} says it is over
	 * and was not. {@code editable}: its lines can still change.
	 */
	public record WorkDay(LocalDate date, @Nullable IskurWeekStatus status, boolean missed, boolean editable,
			boolean canSubmit, @Nullable Instant submittedAt, Totals totals, @Nullable Decision decision,
			@Nullable Objection objection) {
	}

	/**
	 * One step of the week's history, oldest first: a send, a decision (with the reviewer's reason and checks) or
	 * the intern's objection. {@code date} is the day it is about, null for the whole week; {@code by} is null when
	 * that account is gone.
	 */
	public record HistoryEvent(int step, @Nullable LocalDate date, IskurWeekEventKind kind, Instant at,
			@Nullable Person by,
			@Nullable String text, @Nullable Boolean timeMatchesWork, @Nullable Boolean effortDocumented,
			@Nullable Boolean outputsSufficient) {
	}
}
