package com.dps.teknokent.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.dps.teknokent.domain.IskurReportFrequency;
import com.dps.teknokent.entity.IskurWorkDay;
import com.dps.teknokent.entity.IskurWorkWeek;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.repository.IskurReportFrequencyRepository;
import com.dps.teknokent.repository.IskurWorkDayRepository;
import com.dps.teknokent.repository.IskurWorkWeekRepository;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * The days whose logged time is fixed: in a "daily" program the ones sent and not sent back, team work and peer
 * mentoring alike (Arya, 28 Dec), as the reviewer approves the day's hours. In "both" a sent day stays open until the
 * week goes.
 */
@Component
@RequiredArgsConstructor
public class IskurDayLock {

	private final IskurInternService interns;
	private final IskurWorkWeekRepository weeks;
	private final IskurWorkDayRepository days;
	private final IskurReportFrequencyRepository frequencies;
	private final PeerReportCalendar calendar;

	Set<LocalDate> lockedDays(IskurWorkWeek week) {
		if (IskurReportTimeline.of(frequencies, week.getProgramId())
				.on(week.getWeekStart()) != IskurReportFrequency.DAILY) {
			return Set.of();
		}
		return days.findByWeekIdOrderByWorkDateAsc(week.getId()).stream()
				.filter(day -> !day.getStatus().editable())
				.map(IskurWorkDay::getWorkDate)
				.collect(Collectors.toSet());
	}

	/** Whether the person's mentoring time on {@code date} is fixed; never for anyone who is not a placed intern. */
	private boolean mentoringLocked(UUID userId, LocalDate date) {
		return interns.currentPlacement(userId)
				.flatMap(placement -> weeks.findByProgramIdAndUserIdAndWeekStart(placement.getProgramId(), userId,
						calendar.weekStartOf(date)))
				.filter(week -> lockedDays(week).contains(date))
				.isPresent();
	}

	/** As above, for a session at {@code at}; one still to come is not logged time yet. */
	boolean mentoringLocked(UUID userId, Instant at) {
		return !at.isAfter(calendar.now()) && mentoringLocked(userId, calendar.dateOf(at));
	}

	void requireMentoringOpen(UUID userId, LocalDate date) {
		requireOpen(mentoringLocked(userId, date));
	}

	void requireMentoringOpen(UUID userId, Instant at) {
		requireOpen(mentoringLocked(userId, at));
	}

	private static void requireOpen(boolean locked) {
		if (locked) {
			throw new ConflictException(Texts.forRequest("error.iskurMentoringDayLocked"));
		}
	}
}
