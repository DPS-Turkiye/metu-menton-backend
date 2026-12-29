package com.dps.teknokent.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.IskurWeekStatus;
import com.dps.teknokent.dto.responses.IskurDayCounts;
import com.dps.teknokent.dto.responses.IskurWeekResponse;
import com.dps.teknokent.entity.IskurWorkDay;
import com.dps.teknokent.entity.IskurWorkEntry;

/**
 * One day of a week in a program that sends days: what is logged on it, and the day as it was sent, if it was.
 * Mentoring minutes count as logged work, so a day with only a peer meeting is sent too.
 */
record IskurDayLog(LocalDate date, @Nullable IskurWorkDay sent, IskurWeekResponse.Totals totals) {

	/** What a day sent in several states adds up to: the first of these any day is in. */
	private static final List<IskurWeekStatus> MOST_PRESSING = List.of(IskurWeekStatus.SUBMITTED,
			IskurWeekStatus.REVISION_REQUESTED, IskurWeekStatus.REJECTED, IskurWeekStatus.APPROVED);

	/** The days with logged work or already sent, in order. */
	static List<IskurDayLog> of(List<IskurWorkEntry> lines, IskurMentoringTally.Week mentoring,
			Collection<IskurWorkDay> sentDays) {
		Map<LocalDate, IskurWorkDay> sent = sentDays.stream()
				.collect(Collectors.toMap(IskurWorkDay::getWorkDate, Function.identity()));
		return mentoring.days().stream()
				.map(day -> new IskurDayLog(day.date(), sent.get(day.date()),
						IskurWorkWeekService.totals(linesOn(lines, day.date()::equals),
								mentoring.on(day.date()::equals))))
				.filter(day -> day.sent() != null || day.minutes() > 0)
				.toList();
	}

	static List<IskurWorkEntry> linesOn(List<IskurWorkEntry> lines, Predicate<LocalDate> date) {
		return lines.stream().filter(line -> date.test(line.getEntryDate())).toList();
	}

	int minutes() {
		return totals.teamMinutes() + totals.mentoringMinutes();
	}

	@Nullable
	IskurWeekStatus status() {
		return sent == null ? null : sent.getStatus();
	}

	/** The day is over, has logged work, and was not sent. It can still be sent. */
	boolean missed(LocalDate today) {
		return sent == null && minutes() > 0 && date.isBefore(today);
	}

	/**
	 * Not sent yet and with logged work, or sent back. A day sent back can go again even when its work moved to another
	 * day: otherwise it would wait for a revision for good.
	 */
	boolean sendable(LocalDate today) {
		return !date.isAfter(today) && (sent == null ? minutes() > 0 : sent.getStatus().editable());
	}

	static IskurWeekResponse.Totals sum(Collection<IskurDayLog> days) {
		return new IskurWeekResponse.Totals(days.stream().mapToInt(day -> day.totals().teamMinutes()).sum(),
				days.stream().mapToInt(day -> day.totals().mentoringMinutes()).sum());
	}

	/** In a "daily" program a week's hours are its approved days. */
	static IskurWeekResponse.Totals approved(Collection<IskurDayLog> days) {
		return sum(days.stream().filter(day -> day.status() == IskurWeekStatus.APPROVED).toList());
	}

	/** Where a "daily" week stands, from its sent days: what still needs someone comes first; null with none sent. */
	static @Nullable IskurWeekStatus standing(Collection<IskurWorkDay> sentDays) {
		return MOST_PRESSING.stream()
				.filter(status -> sentDays.stream().anyMatch(day -> day.getStatus() == status))
				.findFirst()
				.orElse(null);
	}

	static @Nullable Instant lastSent(Collection<IskurWorkDay> sentDays) {
		return sentDays.stream().map(IskurWorkDay::getSubmittedAt).max(Comparator.naturalOrder()).orElse(null);
	}

	static IskurDayCounts counts(Collection<IskurWorkDay> sentDays, boolean decided, int missed) {
		return new IskurDayCounts(sentDays.size(),
				decided ? (int) sentDays.stream().filter(day -> day.getStatus() == IskurWeekStatus.SUBMITTED).count()
						: 0,
				(int) sentDays.stream().filter(day -> day.getStatus() == IskurWeekStatus.APPROVED).count(), missed);
	}
}
