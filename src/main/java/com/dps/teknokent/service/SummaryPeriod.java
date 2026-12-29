package com.dps.teknokent.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.entity.Program;
import com.dps.teknokent.util.MeetingSlotTimes;

/**
 * The days one side of a management summary counts, in one program.
 *
 * @param last         the last day counted: {@code to}, or today while the period runs
 * @param running      whether the period still runs; the one it is compared with is cut to as many days and marked the
 *                     same
 * @param comparedWith the running period this earlier one is set against; null for every other period
 */
record SummaryPeriod(Program program, LocalDate from, LocalDate to, LocalDate last, boolean running,
		@Nullable SummaryPeriod comparedWith) {

	/** A calendar week or a program week, by its first and last day. */
	record Week(LocalDate first, LocalDate last) {
	}

	/** One kind of week. */
	@FunctionalInterface
	interface Weeks {

		/** The program's weeks that begin in [first, last], in order. */
		List<Week> beginningIn(Program program, LocalDate first, LocalDate last);
	}

	static SummaryPeriod of(Program program, LocalDate from, LocalDate to, LocalDate today) {
		boolean running = !to.isBefore(today);
		return new SummaryPeriod(program, from, to, running ? today : to, running, null);
	}

	boolean begun() {
		return !last.isBefore(from);
	}

	/** Whether it has a day in common with the program; a date the program leaves open does not limit it. */
	boolean insideProgram() {
		return begun() && overlapsProgram(from, last);
	}

	boolean overlapsProgram(LocalDate first, LocalDate until) {
		return overlaps(program, first, until);
	}

	static boolean overlaps(Program program, LocalDate first, LocalDate until) {
		LocalDate start = program.getStartDate();
		LocalDate end = program.getEndDate();
		return (start == null || !until.isBefore(start)) && (end == null || !first.isAfter(end));
	}

	boolean isWholeProgram() {
		return from.equals(program.getStartDate()) && to.equals(program.getEndDate());
	}

	/** The month before in the same program; null when this is not one month, or part of one from its first day. */
	@Nullable
	SummaryPeriod monthBefore() {
		LocalDate monthEnd = from.with(TemporalAdjusters.lastDayOfMonth());
		if (!begun() || from.getDayOfMonth() != 1 || to.isAfter(monthEnd)) {
			return null;
		}
		LocalDate first = from.minusMonths(1);
		LocalDate end = from.minusDays(1);
		boolean wholeMonth = !running && to.equals(monthEnd);
		return compared(program, first, wholeMonth ? end : sameDaysFrom(first, end));
	}

	/** The semester {@code before}, or as many of its days as this running one has had; null without its dates. */
	@Nullable
	SummaryPeriod semesterBefore(Program before) {
		LocalDate first = before.getStartDate();
		LocalDate end = before.getEndDate();
		if (!begun() || first == null || end == null) {
			return null;
		}
		return compared(before, first, running ? sameDaysFrom(first, end) : end);
	}

	private SummaryPeriod compared(Program in, LocalDate first, LocalDate end) {
		return new SummaryPeriod(in, first, end, end, running, running ? this : null);
	}

	private LocalDate sameDaysFrom(LocalDate first, LocalDate limit) {
		LocalDate end = first.plusDays(ChronoUnit.DAYS.between(from, last));
		return end.isAfter(limit) ? limit : end;
	}

	/**
	 * The weeks a weekly number counts: those that begin in the period and are over, as a week still going on has only
	 * drafts and late-comers. Next to a running period it is as many weeks as that one had: the same number of days may
	 * hold fewer or more, as the weekdays fall differently.
	 */
	List<Week> finishedWeeks(Weeks weeks, LocalDate today) {
		if (comparedWith != null) {
			int count = comparedWith.finishedWeeks(weeks, today).size();
			// Exactly one week begins in any seven days in a row.
			return weeks.beginningIn(program, from, from.plusWeeks(count).minusDays(1));
		}
		LocalDate overBefore = running ? last : today;
		return weeks.beginningIn(program, from, last).stream()
				.filter(week -> week.last().isBefore(overBefore))
				.toList();
	}

	Instant start() {
		return from.atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
	}

	/** The end of the period, exclusive: the end of its last day, or now while that day is today. */
	Instant end(Instant now) {
		Instant end = last.plusDays(1).atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
		return end.isAfter(now) ? now : end;
	}
}
