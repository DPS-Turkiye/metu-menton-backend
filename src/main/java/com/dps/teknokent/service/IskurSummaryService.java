package com.dps.teknokent.service;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.IskurReportFrequency;
import com.dps.teknokent.domain.IskurSummaryAccess;
import com.dps.teknokent.domain.IskurTaskStatus;
import com.dps.teknokent.domain.IskurWeekStatus;
import com.dps.teknokent.domain.IskurWorkEntryKind;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.dto.responses.IskurWeekResponse;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Iskur;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.TeamHours;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.TeamTasks;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.WeeklyLogs;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurTask;
import com.dps.teknokent.entity.IskurWorkWeek;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurReportFrequencyRepository;
import com.dps.teknokent.repository.IskurTaskRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
import com.dps.teknokent.repository.IskurWorkEntryRepository;
import com.dps.teknokent.repository.IskurWorkWeekRepository;

import lombok.RequiredArgsConstructor;

/** The İŞKUR side of the management summary: a whole program's team hours, weekly logs and tasks for a period. */
@Service
@RequiredArgsConstructor
class IskurSummaryService {

	/** Hours of a log that was refused, sent back or never sent are not agreed work. */
	private static final Set<IskurWeekStatus> COUNTED_LOGS = EnumSet.of(IskurWeekStatus.SUBMITTED,
			IskurWeekStatus.APPROVED);
	private static final int WEEKDAYS = 5;

	private final ProgramFeatureAccess featureAccess;
	private final IskurUnitScope unitScope;
	private final IskurWeekTrackingService weekTracking;
	private final PeerReportCalendar calendar;
	private final IskurPlacementRepository placements;
	private final IskurTeamRepository teams;
	private final IskurTaskRepository tasks;
	private final IskurWorkEntryRepository entries;
	private final IskurWorkWeekRepository weeks;
	private final IskurReportFrequencyRepository frequencies;

	/** Only someone who runs İŞKUR in all the program's units reads its totals. */
	@Transactional(readOnly = true)
	public IskurSummaryAccess accessOf(AppUser actor, Program program) {
		if (!program.has(ProgramFeature.ISKUR)) {
			return IskurSummaryAccess.NOT_IN_PROGRAM;
		}
		boolean runsAll = featureAccess.of(actor, program).contains(ProgramFeature.ISKUR)
				&& unitScope.overseesEveryUnit(actor.getId(), program.getId());
		return runsAll ? IskurSummaryAccess.AVAILABLE : IskurSummaryAccess.NOT_AVAILABLE_TO_YOU;
	}

	@Transactional(readOnly = true)
	public Iskur of(SummaryPeriod period, Instant now) {
		List<IskurPlacement> placed = placements.findByProgramId(period.program().getId());
		return new Iskur(hours(period, placed), logs(period, placed), tasksByTeam(period, now));
	}

	/**
	 * Team work by the day it was done, against the weekly target spread over the weekdays. In a running period both
	 * cover its finished weeks only: this week's logs are still drafts, so its target alone would look like a gap.
	 */
	private @Nullable TeamHours hours(SummaryPeriod period, List<IskurPlacement> placed) {
		LocalDate from = period.from();
		LocalDate until = period.last();
		if (period.running()) {
			List<SummaryPeriod.Week> finished = period.finishedWeeks(IskurSummaryService::weeksBeginningIn,
					calendar.today());
			if (finished.isEmpty()) {
				return null;
			}
			from = finished.getFirst().first();
			until = finished.getLast().last();
		}
		return hoursBetween(from, until, period, placed);
	}

	private TeamHours hoursBetween(LocalDate from, LocalDate until, SummaryPeriod period,
			List<IskurPlacement> placed) {
		List<IskurPlacement> placedByThen = placed.stream()
				.filter(placement -> weekTracking.expected(placement, calendar.weekStartOf(until)))
				.toList();
		boolean anyTarget = false;
		int withoutWorkDays = 0;
		long minutesTimesDays = 0;
		for (IskurPlacement placement : placedByThen) {
			IskurWeekResponse.Split split = IskurWorkWeekService.split(placement);
			if (split == null) {
				withoutWorkDays++;
			} else {
				anyTarget = true;
				minutesTimesDays += (long) split.teamMinutes() * targetDays(period, placement, from, until);
			}
		}
		long logged = entries.sumMinutes(period.program().getId(), IskurWorkEntryKind.TEAM, COUNTED_LOGS,
				from, until);
		Integer target = anyTarget ? Math.toIntExact(Math.round((double) minutesTimesDays / WEEKDAYS)) : null;
		return new TeamHours(until, Math.toIntExact(logged), target, withoutWorkDays);
	}

	/** The weekdays from {@code from} to {@code until} on which the placed student owed team work. */
	private long targetDays(SummaryPeriod period, IskurPlacement placement, LocalDate from, LocalDate until) {
		return from.datesUntil(until.plusDays(1))
				.filter(PeerReportCalendar::isWorkingDay)
				.filter(day -> period.overlapsProgram(day, day))
				.filter(day -> weekTracking.expected(placement, calendar.weekStartOf(day)))
				.count();
	}

	/** The weeks from Monday that begin in [first, last] and touch the program's dates. */
	private static List<SummaryPeriod.Week> weeksBeginningIn(Program program, LocalDate first, LocalDate last) {
		return Stream.iterate(first.with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY)),
				monday -> !monday.isAfter(last), monday -> monday.plusWeeks(1))
				.map(monday -> new SummaryPeriod.Week(monday, monday.plusDays(6)))
				.filter(week -> SummaryPeriod.overlaps(program, week.first(), week.last()))
				.toList();
	}

	/**
	 * Logs of the weeks that begin in the period, touch the program's dates and are over. A week sent only day by day
	 * has no weekly log to send.
	 */
	private @Nullable WeeklyLogs logs(SummaryPeriod period, List<IskurPlacement> placed) {
		IskurReportTimeline timeline = IskurReportTimeline.of(frequencies, period.program().getId());
		List<LocalDate> mondays = period.finishedWeeks(IskurSummaryService::weeksBeginningIn, calendar.today())
				.stream()
				.map(SummaryPeriod.Week::first)
				.filter(monday -> timeline.on(monday) != IskurReportFrequency.DAILY)
				.toList();
		if (mondays.isEmpty()) {
			return null;
		}
		int expected = (int) placed.stream()
				.mapToLong(placement -> mondays.stream()
						.filter(monday -> weekTracking.expected(placement, monday))
						.count())
				.sum();
		if (expected == 0) {
			return null;
		}
		Map<UUID, IskurPlacement> byStudent = placed.stream()
				.collect(Collectors.toMap(IskurPlacement::getUserId, Function.identity()));
		List<IskurWorkWeek> sent = weeks.findByProgramIdAndWeekStartIn(period.program().getId(), mondays).stream()
				.filter(week -> week.getStatus() != IskurWeekStatus.DRAFT)
				.filter(week -> {
					IskurPlacement placement = byStudent.get(week.getUserId());
					return placement != null && weekTracking.expected(placement, week.getWeekStart());
				})
				.toList();
		int approved = (int) sent.stream().filter(week -> week.getStatus() == IskurWeekStatus.APPROVED).count();
		return new WeeklyLogs(expected, sent.size(), approved);
	}

	/**
	 * Only the tasks students were given: a coordinator's task that a leader handed out is counted through those, so
	 * never twice. A handed-over task is neither done nor open.
	 */
	private List<TeamTasks> tasksByTeam(SummaryPeriod period, Instant now) {
		UUID programId = period.program().getId();
		Map<UUID, List<IskurTask>> byTeam = tasks.findByProgramId(programId).stream()
				.filter(task -> task.getStatus() != IskurTaskStatus.HANDED_OVER)
				.collect(Collectors.groupingBy(IskurTask::getTeamId));
		Instant start = period.start();
		Instant end = period.end(now);
		return teams.findByProgramIdOrderBySortOrderAscCreatedAtAsc(programId).stream()
				.map(team -> {
					int done = 0;
					int open = 0;
					int overdue = 0;
					for (IskurTask task : byTeam.getOrDefault(team.getId(), List.of())) {
						Instant completedAt = task.getCompletedAt();
						boolean doneByThen = completedAt != null && completedAt.isBefore(end);
						if (doneByThen && !completedAt.isBefore(start)) {
							done++;
						} else if (!doneByThen && task.getCreatedAt().isBefore(end)) {
							open++;
							if (task.getDueDate().isBefore(period.last())) {
								overdue++;
							}
						}
					}
					return new TeamTasks(team.getName(), done, open, overdue);
				})
				.toList();
	}
}
