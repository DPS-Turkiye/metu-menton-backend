package com.dps.teknokent.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.IskurReportFrequency;
import com.dps.teknokent.dto.requests.IskurWeekObjectionRequest;
import com.dps.teknokent.dto.responses.IskurWeekResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurWorkDay;
import com.dps.teknokent.entity.IskurWorkWeek;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.IskurWorkDayRepository;
import com.dps.teknokent.repository.IskurWorkEntryRepository;
import com.dps.teknokent.repository.IskurWorkWeekRepository;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * Sending a single day of the work log, in the programs whose coordinator chose it ({@link IskurReportFrequency}). The
 * lines are saved with the week ({@link IskurWorkWeekService#saveEntries}); a late day can still be sent.
 */
@Service
@RequiredArgsConstructor
public class IskurWorkDayService {

	private final IskurWorkWeekService workWeeks;
	private final IskurWorkWeekRepository weeks;
	private final IskurWorkDayRepository days;
	private final IskurWorkEntryRepository entries;
	private final IskurMentoringTally tally;
	private final PeerReportCalendar calendar;
	private final IskurWeekHistoryService history;

	/**
	 * Sends the day, or sends it again after a revision. Only in "daily" is the reviewer told, who has to decide on it;
	 * in "both" the day just shows on their page (Arya, 28 Dec).
	 */
	@Transactional
	public IskurWeekResponse submit(UUID actorId, LocalDate weekStart, LocalDate date) {
		IskurPlacement me = workWeeks.placementOf(actorId);
		LocalDate monday = workWeeks.requireReachable(me, weekStart);
		workWeeks.requireOpenProgram(me.getProgramId());
		IskurReportFrequency frequency = workWeeks.frequencyOf(me.getProgramId(), monday);
		if (!frequency.sendsDays()) {
			throw new ConflictException(Texts.forRequest("error.iskurDaysNotSent"));
		}
		if (date.isBefore(monday) || date.isAfter(monday.plusDays(6)) || date.isAfter(calendar.today())) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurDayDate"));
		}
		IskurWorkWeek week = workWeeks.editableWeek(me, monday);
		AppUser intern = workWeeks.requireUser(actorId);
		List<IskurWorkDay> sentDays = days.findByWeekIdOrderByWorkDateAsc(week.getId());
		IskurDayLog day = IskurDayLog
				.of(entries.findByWeekIdOrderByEntryDateAscSortOrderAsc(week.getId()), tally.of(intern, monday),
						sentDays)
				.stream()
				.filter(found -> found.date().equals(date))
				.findFirst()
				.orElse(null);
		if (day == null || day.minutes() == 0) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurDayEmpty"));
		}
		if (!day.sendable(calendar.today())) {
			throw new ConflictException(Texts.forRequest("error.iskurDaySent"));
		}
		Instant now = calendar.now();
		IskurWorkDay sent = day.sent() == null ? new IskurWorkDay(week.getId(), date, now) : day.sent();
		sent.submit(now);
		IskurWorkWeek saved = saveBoth(week, sent, now);
		history.submitted(saved, date, now);
		if (frequency == IskurReportFrequency.DAILY) {
			workWeeks.notifyReviewers(me, saved, "notification.iskurDaySubmitted", intern.getFullName(),
					IskurWorkWeekService.dayList(List.of(date)));
		}
		return workWeeks.response(me, monday, saved);
	}

	/** Answers a revision or a rejection of one day, once; the program's coordinators are told. */
	@Transactional
	public IskurWeekResponse object(UUID actorId, LocalDate weekStart, LocalDate date,
			IskurWeekObjectionRequest request) {
		IskurPlacement me = workWeeks.placementOf(actorId);
		LocalDate monday = IskurTaskService.requireMonday(PeerReportCalendar.requirePlausible(weekStart));
		workWeeks.requireOpenProgram(me.getProgramId());
		IskurWorkWeek week = weeks.findByProgramIdAndUserIdAndWeekStart(me.getProgramId(), actorId, monday)
				.orElseThrow(() -> new ConflictException(Texts.forRequest("error.iskurDayNotDecided")));
		IskurWorkDay day = days.findByWeekIdOrderByWorkDateAsc(week.getId()).stream()
				.filter(found -> found.getWorkDate().equals(date))
				.findFirst()
				.orElseThrow(() -> new ConflictException(Texts.forRequest("error.iskurDayNotDecided")));
		IskurWorkWeekService.requireObjectable(day, "error.iskurDayNotDecided");
		String objection = request.objection().strip();
		Instant now = calendar.now();
		day.object(objection, now);
		IskurWorkWeek saved = saveBoth(week, day, now);
		history.objected(saved, date, objection, now);
		workWeeks.notifyCoordinators(me, workWeeks.requireUser(actorId), "notification.iskurDayObjection", date);
		return workWeeks.response(me, monday, saved);
	}

	/**
	 * The week is saved too, under its version check: that keeps a day from being sent while another tab changes its
	 * lines, and the history's steps in order.
	 */
	private IskurWorkWeek saveBoth(IskurWorkWeek week, IskurWorkDay day, Instant now) {
		return IskurWorkWeekService.savedOrConflict(() -> {
			week.setUpdatedAt(now);
			IskurWorkWeek saved = weeks.saveAndFlush(week);
			days.saveAndFlush(day);
			return saved;
		});
	}
}
