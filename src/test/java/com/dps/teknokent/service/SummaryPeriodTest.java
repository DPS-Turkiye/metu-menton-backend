package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.entity.Program;

class SummaryPeriodTest {

	private static final LocalDate TODAY = LocalDate.of(2027, 3, 17);
	private final Program program = program(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 6, 30));

	@Test
	void aRunningMonthIsComparedWithAsManyDaysOfTheMonthBefore() {
		SummaryPeriod march = period("2027-03-01", "2027-03-31");

		assertThat(march.running()).isTrue();
		assertThat(march.last()).isEqualTo(TODAY);
		expectBefore(march, "2027-02-01", "2027-02-17");
	}

	@Test
	void aFinishedMonthIsComparedWithTheWholeMonthBefore() {
		// February has 28 days and January 31: all of January counts, not its first 28 days.
		expectBefore(period("2027-02-01", "2027-02-28"), "2027-01-01", "2027-01-31");
		expectBefore(SummaryPeriod.of(program, LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31),
				LocalDate.of(2027, 5, 2)), "2027-02-01", "2027-02-28");
	}

	@Test
	void aMonthOnItsLastDayDoesNotRunPastAShorterMonthBefore() {
		expectBefore(SummaryPeriod.of(program, LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31),
				LocalDate.of(2027, 3, 31)), "2027-02-01", "2027-02-28");
	}

	@Test
	void otherRangesAndMonthsThatHaveNotBegunAreComparedWithNothing() {
		assertThat(period("2027-02-05", "2027-02-20").monthBefore()).isNull();
		assertThat(period("2027-02-01", "2027-03-10").monthBefore()).isNull();
		assertThat(period("2027-04-01", "2027-04-30").monthBefore()).isNull();
	}

	@Test
	void aRunningSemesterIsComparedWithItsFirstDaysAndAFinishedOneWithAllOfIt() {
		Program fall = program(LocalDate.of(2026, 9, 14), LocalDate.of(2027, 1, 15));
		SummaryPeriod running = period("2027-02-01", "2027-06-30");
		assertThat(running.isWholeProgram()).isTrue();
		SummaryPeriod partOfFall = running.semesterBefore(fall);
		assertThat(partOfFall).isNotNull();
		assertThat(partOfFall.from()).isEqualTo("2026-09-14");
		assertThat(partOfFall.last()).isEqualTo("2026-10-28");
		assertThat(partOfFall.program()).isSameAs(fall);

		SummaryPeriod finished = SummaryPeriod.of(program, LocalDate.of(2027, 2, 1), LocalDate.of(2027, 6, 30),
				LocalDate.of(2027, 7, 5));
		SummaryPeriod allOfFall = finished.semesterBefore(fall);
		assertThat(allOfFall).isNotNull();
		assertThat(allOfFall.last()).isEqualTo("2027-01-15");
		assertThat(finished.semesterBefore(program(LocalDate.of(2026, 9, 14), null))).isNull();
	}

	@Test
	void aRunningMonthAndTheOneBeforeHaveTheSameNumberOfFinishedWeeks() {
		// On Sunday 27 December the weeks from 7 and 14 December are over; 1–27 November had three weeks that were.
		Program fall = program(LocalDate.of(2026, 9, 14), LocalDate.of(2027, 1, 15));
		LocalDate today = LocalDate.of(2026, 12, 27);
		SummaryPeriod december = SummaryPeriod.of(fall, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), today);
		SummaryPeriod november = december.monthBefore();

		assertThat(november).isNotNull();
		assertThat(finishedWeeks(december, today)).containsExactly("2026-12-07", "2026-12-14");
		assertThat(finishedWeeks(november, today)).containsExactly("2026-11-02", "2026-11-09");
	}

	@Test
	void beforeAWeekIsOverBothSidesHaveNone() {
		LocalDate today = LocalDate.of(2027, 3, 4);
		SummaryPeriod march = SummaryPeriod.of(program, LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31), today);
		SummaryPeriod february = march.monthBefore();

		assertThat(february).isNotNull();
		assertThat(finishedWeeks(march, today)).isEmpty();
		assertThat(finishedWeeks(february, today)).isEmpty();
	}

	@Test
	void aFinishedMonthHasAllItsWeeks() {
		LocalDate today = LocalDate.of(2027, 5, 2);
		SummaryPeriod march = SummaryPeriod.of(program, LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31), today);
		SummaryPeriod february = march.monthBefore();

		assertThat(february).isNotNull();
		assertThat(finishedWeeks(march, today)).hasSize(5);
		assertThat(finishedWeeks(february, today)).hasSize(4);
	}

	@Test
	void aPeriodOutsideTheProgramsDatesOrStillToComeIsNotInsideIt() {
		assertThat(period("2027-02-01", "2027-02-28").insideProgram()).isTrue();
		assertThat(period("2027-01-01", "2027-01-31").insideProgram()).isFalse();
		assertThat(period("2027-04-01", "2027-04-30").insideProgram()).isFalse();
		assertThat(SummaryPeriod.of(program(null, null), LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 31), TODAY)
				.insideProgram()).isTrue();
	}

	/** The first days of its finished program weeks, which begin on Mondays here. */
	private static List<String> finishedWeeks(SummaryPeriod period, LocalDate today) {
		return period.finishedWeeks(ProgramAttendanceService::weeksBeginningIn, today).stream()
				.map(week -> week.first().toString())
				.toList();
	}

	private static void expectBefore(SummaryPeriod period, String first, String last) {
		SummaryPeriod before = period.monthBefore();
		assertThat(before).isNotNull();
		assertThat(before.from()).isEqualTo(first);
		assertThat(before.last()).isEqualTo(last);
		assertThat(before.running()).isEqualTo(period.running());
	}

	private SummaryPeriod period(String from, String to) {
		return SummaryPeriod.of(program, LocalDate.parse(from), LocalDate.parse(to), TODAY);
	}

	private static Program program(LocalDate start, LocalDate end) {
		Program program = new Program();
		program.setStartDate(start);
		program.setEndDate(end);
		return program;
	}
}
