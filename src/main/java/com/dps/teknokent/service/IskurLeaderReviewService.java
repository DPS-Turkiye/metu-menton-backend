package com.dps.teknokent.service;

import java.text.Collator;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.IskurReportFrequency;
import com.dps.teknokent.domain.IskurTeamRole;
import com.dps.teknokent.domain.IskurWeekDecision;
import com.dps.teknokent.domain.IskurWeekStatus;
import com.dps.teknokent.domain.IskurWorkEntryKind;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.dto.requests.IskurDayDecisionRequest;
import com.dps.teknokent.dto.requests.IskurWeekDecisionRequest;
import com.dps.teknokent.dto.responses.IskurLeaderQueueResponse;
import com.dps.teknokent.dto.responses.IskurLeaderWeekResponse;
import com.dps.teknokent.dto.responses.IskurWeekResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurTask;
import com.dps.teknokent.entity.IskurWorkDay;
import com.dps.teknokent.entity.IskurWorkEntry;
import com.dps.teknokent.entity.IskurWorkWeek;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurTaskRepository;
import com.dps.teknokent.repository.IskurWorkDayRepository;
import com.dps.teknokent.repository.IskurWorkEntryRepository;
import com.dps.teknokent.repository.IskurWorkWeekRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * The leader's weekly review (Figma 4.1). A member's week goes to every leader of their team; a leader's own week goes
 * to the program's coordinators (product decision, 18 Dec). The
 * reviewer sees team work in full and peer mentoring as numbers only (rules frame 322:3413): the week is built from
 * {@link IskurMentoringTally}, never from a meeting report. The coordinators also see every other sent week, read-only:
 * a leader's approval of a member's week is final.
 */
@Service
@RequiredArgsConstructor
public class IskurLeaderReviewService {

	private static final Locale TR = Locale.forLanguageTag("tr");

	private final IskurInternService interns;
	private final IskurPlacementRepository placements;
	private final IskurWorkWeekRepository weeks;
	private final IskurWorkEntryRepository entries;
	private final IskurTaskRepository tasks;
	private final AppUserRepository users;
	private final ProgramRepository programs;
	private final IskurWorkWeekService workWeeks;
	private final NotificationService notifications;
	private final IskurMentoringTally tally;
	private final PeerReportCalendar calendar;
	private final CoordinatorProgramService coordinatorProgramService;
	private final IskurWeekHistoryService history;
	private final IskurUnitScope unitScope;
	private final IskurWorkDayRepository workDays;

	/**
	 * Who decides on this person's week: every leader of their team, whoever they are placed under (21 Dec: both
	 * leaders approve); the first decision wins. Empty for a leader (18 Dec: a leader's week goes straight to the
	 * coordinators, never to a fellow leader) and for a member of a team without a leader: those weeks fall to the
	 * program's coordinators. Worked out on every read, so weeks already waiting follow the rule without a migration.
	 */
	static Set<UUID> reviewersOf(IskurPlacement person, List<IskurPlacement> teammates) {
		if (person.getTeamRole() == IskurTeamRole.LEADER) {
			return Set.of();
		}
		return teammates.stream()
				.filter(placement -> placement.getTeamRole() == IskurTeamRole.LEADER)
				.map(IskurPlacement::getUserId)
				.filter(id -> !id.equals(person.getUserId()))
				.collect(Collectors.toCollection(LinkedHashSet::new));
	}

	/** "Haftalık kayıtlar": the people whose week the caller reviews, for one week. */
	@Transactional(readOnly = true)
	public IskurLeaderQueueResponse queue(UUID actorId, @Nullable LocalDate weekStart) {
		IskurPlacement me = requireLeader(actorId);
		LocalDate monday = weekStart == null ? calendar.weekStartOf(calendar.today())
				: IskurTaskService.requireMonday(PeerReportCalendar.requirePlausible(weekStart));
		return new IskurLeaderQueueResponse(monday, rows(me.getProgramId(), revieweesOf(me), monday));
	}

	@Transactional(readOnly = true)
	public IskurLeaderWeekResponse week(UUID actorId, UUID weekId) {
		IskurPlacement me = requireLeader(actorId);
		Reviewed reviewed = requireReviewed(me, weekId);
		return response(reviewed, rows(me.getProgramId(), revieweesOf(me), reviewed.week().getWeekStart()), true);
	}

	/**
	 * Approves, sends back or rejects a sent week. A revision or a rejection needs a reason, which the intern sees and
	 * may object to. The intern is notified.
	 */
	@Transactional
	public IskurLeaderWeekResponse decide(UUID actorId, UUID weekId, IskurWeekDecisionRequest request) {
		IskurPlacement me = requireLeader(actorId);
		Reviewed decided = decideWeek(actorId, requireReviewed(me, weekId), request);
		return response(decided, rows(me.getProgramId(), revieweesOf(me), decided.week().getWeekStart()), true);
	}

	/** In a "daily" program: the same decision, on one or more sent days of the week at once. */
	@Transactional
	public IskurLeaderWeekResponse decideDays(UUID actorId, UUID weekId, IskurDayDecisionRequest request) {
		IskurPlacement me = requireLeader(actorId);
		Reviewed decided = decideDays(actorId, requireReviewed(me, weekId), request);
		return response(decided, rows(me.getProgramId(), revieweesOf(me), decided.week().getWeekStart()), true);
	}

	/**
	 * The coordinators' queue: the leaders' weeks, and the weeks of members whose team has no leader, in the units the
	 * caller oversees ({@link IskurUnitScope}).
	 */
	@Transactional(readOnly = true)
	public IskurLeaderQueueResponse coordinatorQueue(UUID actorId, UUID programId, @Nullable LocalDate weekStart) {
		Program program = requireCoordinated(actorId, programId);
		LocalDate monday = weekStart == null ? calendar.weekStartOf(calendar.today())
				: IskurTaskService.requireMonday(PeerReportCalendar.requirePlausible(weekStart));
		return new IskurLeaderQueueResponse(monday,
				rows(program.getId(), fallbackPeople(program.getId(), unitScope.teamsOf(actorId, programId)), monday));
	}

	/**
	 * Any sent week in the units the caller oversees. The coordinators decide only the ones in their queue; a member's
	 * week stays with their leader and is shown here read-only, the leader's decision included.
	 */
	@Transactional(readOnly = true)
	public IskurLeaderWeekResponse coordinatorWeek(UUID actorId, UUID programId, UUID weekId) {
		Program program = requireCoordinated(actorId, programId);
		Predicate<UUID> overseen = unitScope.teamsOf(actorId, programId);
		List<IskurPlacement> fallback = fallbackPeople(program.getId(), overseen);
		Reviewed reviewed = requireOverseen(requireSent(program, weekId), overseen);
		boolean theirs = fallback.stream()
				.anyMatch(placement -> placement.getUserId().equals(reviewed.person().getId()));
		return response(reviewed, rows(program.getId(), fallback, reviewed.week().getWeekStart()), theirs);
	}

	@Transactional
	public IskurLeaderWeekResponse coordinatorDecide(UUID actorId, UUID programId, UUID weekId,
			IskurWeekDecisionRequest request) {
		Program program = requireCoordinated(actorId, programId);
		Predicate<UUID> overseen = unitScope.teamsOf(actorId, programId);
		Reviewed decided = decideWeek(actorId, requireOverseen(requireFallback(program, weekId), overseen), request);
		return response(decided, rows(program.getId(), fallbackPeople(program.getId(), overseen),
				decided.week().getWeekStart()), true);
	}

	@Transactional
	public IskurLeaderWeekResponse coordinatorDecideDays(UUID actorId, UUID programId, UUID weekId,
			IskurDayDecisionRequest request) {
		Program program = requireCoordinated(actorId, programId);
		Predicate<UUID> overseen = unitScope.teamsOf(actorId, programId);
		Reviewed decided = decideDays(actorId, requireOverseen(requireFallback(program, weekId), overseen), request);
		return response(decided, rows(program.getId(), fallbackPeople(program.getId(), overseen),
				decided.week().getWeekStart()), true);
	}

	private Reviewed decideWeek(UUID actorId, Reviewed reviewed, IskurWeekDecisionRequest request) {
		IskurWorkWeek week = reviewed.week();
		requireDecidable(actorId, week);
		if (week.getStatus() != IskurWeekStatus.SUBMITTED) {
			throw new ConflictException(Texts.forRequest("error.iskurWeekNotSubmitted"));
		}
		String reason = reasonOf(request);
		Instant now = calendar.now();
		week.decide(request.decision(), reason, request.timeMatchesWork(), request.effortDocumented(),
				request.outputsSufficient(), actorId, now);
		IskurWorkWeek saved = IskurWorkWeekService.savedOrConflict(() -> weeks.saveAndFlush(week));
		history.decided(saved, null, actorId, request, reason, now);
		AppUser intern = reviewed.person();
		notifyDecided(intern, "notification.iskurWeekDecided", request.decision(), leaderName(actorId),
				"/student/work-log?view=weekly&week=" + saved.getWeekStart());
		return new Reviewed(saved, reviewed.placement(), intern);
	}

	/** All the named days or none: one that is not waiting for a decision refuses the whole request. */
	private Reviewed decideDays(UUID actorId, Reviewed reviewed, IskurDayDecisionRequest request) {
		IskurWorkWeek week = reviewed.week();
		requireDecidable(actorId, week);
		// In "both" a sent day is only for reading; the week is what gets decided.
		if (workWeeks.frequencyOf(week.getProgramId(), week.getWeekStart()) != IskurReportFrequency.DAILY) {
			throw new ConflictException(Texts.forRequest("error.iskurDaysNotDecided"));
		}
		Set<LocalDate> dates = new TreeSet<>(request.dates());
		List<IskurWorkDay> days = workDays.findByWeekIdOrderByWorkDateAsc(week.getId()).stream()
				.filter(day -> dates.contains(day.getWorkDate()) && day.getStatus() == IskurWeekStatus.SUBMITTED)
				.toList();
		if (days.size() != dates.size()) {
			throw new ConflictException(Texts.forRequest("error.iskurDayNotSubmitted"));
		}
		IskurWeekDecisionRequest review = request.review();
		String reason = reasonOf(review);
		Instant now = calendar.now();
		days.forEach(day -> day.decide(review.decision(), reason, review.timeMatchesWork(), review.effortDocumented(),
				review.outputsSufficient(), actorId, now));
		IskurWorkWeek saved = IskurWorkWeekService.savedOrConflict(() -> {
			week.setUpdatedAt(now);
			IskurWorkWeek checked = weeks.saveAndFlush(week);
			workDays.saveAllAndFlush(days);
			return checked;
		});
		days.forEach(day -> history.decided(saved, day.getWorkDate(), actorId, review, reason, now));
		AppUser intern = reviewed.person();
		notifyDecided(intern, "notification.iskurDayDecided", review.decision(), leaderName(actorId),
				"/student/work-log?view=daily&week=" + saved.getWeekStart(),
				IskurWorkWeekService.dayList(dates));
		return new Reviewed(saved, reviewed.placement(), intern);
	}

	private String leaderName(UUID actorId) {
		return users.findById(actorId).map(AppUser::getFullName).orElse("");
	}

	private void notifyDecided(AppUser intern, String key, IskurWeekDecision decision, String leaderName, String href,
			Object... details) {
		Object[] all = Stream.concat(Stream.of(leaderName), Arrays.stream(details)).toArray();
		notifications.create(intern, NotificationCategory.GENERAL, Texts.get(intern, key + ".title"),
				Texts.get(intern, key + "." + decision.name(), all), href);
	}

	private static @Nullable String reasonOf(IskurWeekDecisionRequest request) {
		String reason = TextUtils.normalizeOptional(request.reason());
		if (request.decision() != IskurWeekDecision.APPROVE && reason == null) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurWeekReasonRequired"));
		}
		return reason;
	}

	private void requireDecidable(UUID actorId, IskurWorkWeek week) {
		// A coordinator or an admin may also be placed as an intern: never on their own week.
		if (week.getUserId().equals(actorId)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.iskurWeekOwn"));
		}
		programs.findById(week.getProgramId())
				.filter(program -> program.getStatus() == ProgramStatus.COMPLETED)
				.ifPresent(program -> {
					throw new InvalidRequestException(Texts.forRequest("error.iskurProgramArchived"));
				});
	}

	/** {@code reviewer}: the caller may decide this week once it is sent; false for a coordinator's read-only view. */
	private IskurLeaderWeekResponse response(Reviewed reviewed, List<IskurLeaderQueueResponse.Row> queue,
			boolean reviewer) {
		IskurWorkWeek week = reviewed.week();
		IskurReportFrequency frequency = workWeeks.frequencyOf(week.getProgramId(), week.getWeekStart());
		boolean daily = frequency == IskurReportFrequency.DAILY;
		LocalDate today = calendar.today();
		List<IskurWorkEntry> allLines = entries.findByWeekIdOrderByEntryDateAscSortOrderAsc(week.getId());
		IskurMentoringTally.Week allMentoring = tally.of(reviewed.person(), week.getWeekStart());
		List<IskurDayLog> dayLogs = !frequency.sendsDays() ? List.of()
				: IskurDayLog.of(allLines, allMentoring, workDays.findByWeekIdOrderByWorkDateAsc(week.getId()));
		// Until the week itself is sent, a day the intern has not sent is still their own.
		Predicate<LocalDate> shown = shownDays(week, dayLogs);
		List<IskurWorkEntry> lines = IskurDayLog.linesOn(allLines, shown);
		IskurMentoringTally.Week mentoring = allMentoring.on(shown);
		Map<UUID, IskurTask> linked = tasks.findAllById(lines.stream()
				.map(IskurWorkEntry::getTaskId)
				.filter(Objects::nonNull)
				.collect(Collectors.toSet())).stream()
				.collect(Collectors.toMap(IskurTask::getId, Function.identity()));
		List<IskurLeaderWeekResponse.TeamLine> team = lines.stream()
				.filter(line -> line.getKind() == IskurWorkEntryKind.TEAM)
				.map(line -> {
					UUID taskId = line.getTaskId();
					IskurTask task = taskId == null ? null : linked.get(taskId);
					return new IskurLeaderWeekResponse.TeamLine(line.getEntryDate(), line.getTitle(),
							line.getMinutes(), line.getOutput(), line.getNote(),
							task == null ? null : task.getStatus(), task == null ? null : task.getHandoverReason());
				})
				.toList();
		Map<LocalDate, List<IskurWorkEntry>> supportByDay = lines.stream()
				.filter(line -> line.getKind() == IskurWorkEntryKind.SUPPORT_ACTIVITY)
				.collect(Collectors.groupingBy(IskurWorkEntry::getEntryDate));
		List<IskurLeaderWeekResponse.Day> days = new ArrayList<>();
		for (IskurMentoringTally.Day day : mentoring.days()) {
			List<IskurWorkEntry> support = supportByDay.getOrDefault(day.date(), List.of());
			int minutes = day.minutes() + support.stream().mapToInt(IskurWorkEntry::getMinutes).sum();
			if (day.meetingCount() == 0 && minutes == 0) {
				continue;
			}
			days.add(new IskurLeaderWeekResponse.Day(day.date(), day.meetingCount(), day.reportsSubmitted(),
					day.meetingCount(), minutes, support.stream().map(IskurWorkEntry::getTitle).toList()));
		}
		IskurWeekResponse.Totals logged = IskurWorkWeekService.totals(lines, mentoring);
		IskurWeekResponse.Totals totals = daily ? IskurDayLog.approved(dayLogs) : logged;
		Short weeklyDays = reviewed.placement().getWeeklyDays();
		return new IskurLeaderWeekResponse(week.getId(), week.getWeekStart(),
				new IskurLeaderWeekResponse.Person(reviewed.person().getId(), reviewed.person().getFullName(),
						weeklyDays == null ? null : weeklyDays.intValue()),
				week.getStatus(), week.getSubmittedAt(), IskurWorkWeekService.split(reviewed.placement()),
				totals, team,
				new IskurLeaderWeekResponse.Mentoring(logged.mentoringMinutes(), mentoring.meetingCount(),
						mentoring.reportsSubmitted(), mentoring.meetingCount(), List.copyOf(days)),
				workWeeks.decision(week), IskurWorkWeekService.objection(week),
				reviewer && week.getStatus() == IskurWeekStatus.SUBMITTED, queue, history.of(week),
				frequency, dayLogs.stream()
						.filter(day -> shown.test(day.date()) || day.missed(today))
						.map(day -> workDay(day, shown.test(day.date()), reviewer && daily, today))
						.toList());
	}

	private static Predicate<LocalDate> shownDays(IskurWorkWeek week, List<IskurDayLog> days) {
		if (week.getStatus() != IskurWeekStatus.DRAFT) {
			return date -> true;
		}
		return days.stream().filter(day -> day.sent() != null).map(IskurDayLog::date)
				.collect(Collectors.toSet())::contains;
	}

	private IskurLeaderWeekResponse.WorkDay workDay(IskurDayLog day, boolean shown, boolean decides,
			LocalDate today) {
		IskurWorkDay sent = day.sent();
		return new IskurLeaderWeekResponse.WorkDay(day.date(), day.status(), day.missed(today),
				decides && day.status() == IskurWeekStatus.SUBMITTED, sent == null ? null : sent.getSubmittedAt(),
				shown ? day.totals() : new IskurWeekResponse.Totals(0, 0),
				sent == null ? null : workWeeks.decision(sent),
				sent == null ? null : IskurWorkWeekService.objection(sent));
	}

	private List<IskurPlacement> revieweesOf(IskurPlacement me) {
		List<IskurPlacement> teammates = placements.findByTeamId(me.getTeamId());
		return teammates.stream()
				.filter(placement -> reviewersOf(placement, teammates).contains(me.getUserId()))
				.toList();
	}

	private List<IskurPlacement> fallbackPeople(UUID programId, Predicate<UUID> overseen) {
		return fallbackPeople(programId).stream().filter(placement -> overseen.test(placement.getTeamId())).toList();
	}

	/** The program's people whose week the coordinators review: the leaders, and members of a team without one. */
	List<IskurPlacement> fallbackPeople(UUID programId) {
		Map<UUID, List<IskurPlacement>> byTeam = placements.findByProgramId(programId).stream()
				.collect(Collectors.groupingBy(IskurPlacement::getTeamId));
		return byTeam.values().stream()
				.flatMap(teammates -> teammates.stream()
						.filter(placement -> reviewersOf(placement, teammates).isEmpty()))
				.toList();
	}

	private List<IskurLeaderQueueResponse.Row> rows(UUID programId, List<IskurPlacement> reviewees,
			LocalDate monday) {
		if (reviewees.isEmpty()) {
			return List.of();
		}
		Set<UUID> ids = reviewees.stream().map(IskurPlacement::getUserId).collect(Collectors.toSet());
		Map<UUID, AppUser> people = users.findAllById(ids).stream()
				.collect(Collectors.toMap(AppUser::getId, Function.identity()));
		Map<UUID, IskurWorkWeek> byUser = weeks.findByProgramIdAndWeekStartAndUserIdIn(programId, monday, ids)
				.stream()
				.collect(Collectors.toMap(IskurWorkWeek::getUserId, Function.identity()));
		Map<UUID, List<IskurWorkEntry>> linesByWeek = byUser.isEmpty() ? Map.of()
				: entries.findByWeekIdIn(byUser.values().stream().map(IskurWorkWeek::getId).toList()).stream()
						.collect(Collectors.groupingBy(IskurWorkEntry::getWeekId));
		IskurReportFrequency frequency = workWeeks.frequencyOf(programId, monday);
		Map<UUID, List<IskurWorkDay>> daysByWeek = !frequency.sendsDays() || byUser.isEmpty() ? Map.of()
				: workDays.findByWeekIdInOrderByWorkDateAsc(byUser.values().stream().map(IskurWorkWeek::getId).toList())
						.stream()
						.collect(Collectors.groupingBy(IskurWorkDay::getWeekId));
		Collator collator = Collator.getInstance(TR);
		List<IskurLeaderQueueResponse.Row> rows = new ArrayList<>();
		for (IskurPlacement placement : reviewees) {
			AppUser person = people.get(placement.getUserId());
			if (person == null) {
				continue;
			}
			IskurWorkWeek found = byUser.get(person.getId());
			if (frequency.sendsDays()) {
				rows.add(dayRow(person, found, found == null ? List.of()
						: linesByWeek.getOrDefault(found.getId(), List.of()),
						found == null ? List.of() : daysByWeek.getOrDefault(found.getId(), List.of()), monday,
						frequency));
				continue;
			}
			// A draft is the intern's own until it is sent: its status shows, not its lines or totals.
			boolean draft = found != null && found.getStatus() == IskurWeekStatus.DRAFT;
			IskurWorkWeek week = draft ? null : found;
			List<IskurWorkEntry> lines = week == null ? List.of()
					: linesByWeek.getOrDefault(week.getId(), List.of());
			IskurWeekResponse.Totals totals = week == null ? new IskurWeekResponse.Totals(0, 0)
					: IskurWorkWeekService.totals(lines, tally.of(person, monday));
			rows.add(new IskurLeaderQueueResponse.Row(person.getId(), person.getFullName(),
					week == null ? null : week.getId(), found == null ? null : found.getStatus(),
					week == null ? null : week.getSubmittedAt(), totals.teamMinutes(), totals.mentoringMinutes(),
					null, List.of()));
		}
		rows.sort(Comparator.comparing(IskurLeaderQueueResponse.Row::fullName, collator));
		return rows;
	}

	/** The row of a program that sends days: it opens as soon as one day was sent. */
	private IskurLeaderQueueResponse.Row dayRow(AppUser person, @Nullable IskurWorkWeek week,
			List<IskurWorkEntry> lines, List<IskurWorkDay> sentDays, LocalDate monday,
			IskurReportFrequency frequency) {
		boolean daily = frequency == IskurReportFrequency.DAILY;
		List<IskurDayLog> days = IskurDayLog.of(lines, tally.of(person, monday), sentDays);
		boolean weekSent = week != null && week.getStatus() != IskurWeekStatus.DRAFT;
		IskurWeekResponse.Totals totals = daily ? IskurDayLog.approved(days)
				: IskurDayLog.sum(days.stream().filter(day -> weekSent || day.sent() != null).toList());
		IskurWeekStatus standing = daily ? IskurDayLog.standing(sentDays) : null;
		IskurWeekStatus status = standing != null || week == null ? standing : week.getStatus();
		LocalDate today = calendar.today();
		List<LocalDate> missed = days.stream().filter(day -> day.missed(today)).map(IskurDayLog::date).toList();
		return new IskurLeaderQueueResponse.Row(person.getId(), person.getFullName(),
				week != null && (weekSent || !sentDays.isEmpty()) ? week.getId() : null, status,
				week == null ? null : daily ? IskurDayLog.lastSent(sentDays) : week.getSubmittedAt(),
				totals.teamMinutes(), totals.mentoringMinutes(), IskurDayLog.counts(sentDays, daily,
						missed.size()),
				missed);
	}

	/** Sent, or with at least one sent day; anything else is the intern's own draft. */
	private boolean reached(IskurWorkWeek week) {
		return week.getStatus() != IskurWeekStatus.DRAFT || workDays.existsByWeekId(week.getId());
	}

	/** The week and its person, when the caller reviews that person now; anyone else is told it does not exist. */
	private Reviewed requireReviewed(IskurPlacement me, UUID weekId) {
		IskurWorkWeek week = weeks.findById(weekId)
				.filter(found -> found.getProgramId().equals(me.getProgramId()))
				.filter(this::reached)
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurWeekNotFound")));
		List<IskurPlacement> teammates = placements.findByTeamId(me.getTeamId());
		IskurPlacement person = teammates.stream()
				.filter(placement -> placement.getUserId().equals(week.getUserId()))
				.filter(placement -> reviewersOf(placement, teammates).contains(me.getUserId()))
				.findFirst()
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurWeekNotFound")));
		AppUser user = users.findById(person.getUserId())
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurWeekNotFound")));
		return new Reviewed(week, person, user);
	}

	/** A fallback week of the program: its person's team has no leader to review it. Anything else is not found. */
	private Reviewed requireFallback(Program program, UUID weekId) {
		IskurWorkWeek week = weeks.findById(weekId)
				.filter(found -> found.getProgramId().equals(program.getId()))
				.filter(this::reached)
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurWeekNotFound")));
		IskurPlacement person = fallbackPeople(program.getId()).stream()
				.filter(placement -> placement.getUserId().equals(week.getUserId()))
				.findFirst()
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurWeekNotFound")));
		AppUser user = users.findById(person.getUserId())
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurWeekNotFound")));
		return new Reviewed(week, person, user);
	}

	/** A week in a unit the caller does not oversee is not found, as if it were in another program. */
	private static Reviewed requireOverseen(Reviewed reviewed, Predicate<UUID> overseen) {
		if (!overseen.test(reviewed.placement().getTeamId())) {
			throw new ResourceNotFoundException(Texts.forRequest("error.iskurWeekNotFound"));
		}
		return reviewed;
	}

	/** A {@link #reached} week of someone placed in the program; anything else is not found. */
	private Reviewed requireSent(Program program, UUID weekId) {
		IskurWorkWeek week = weeks.findById(weekId)
				.filter(found -> found.getProgramId().equals(program.getId()))
				.filter(this::reached)
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurWeekNotFound")));
		IskurPlacement person = placements.findByProgramIdAndUserId(program.getId(), week.getUserId())
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurWeekNotFound")));
		AppUser user = users.findById(person.getUserId())
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurWeekNotFound")));
		return new Reviewed(week, person, user);
	}

	Program requireCoordinated(UUID actorId, UUID programId) {
		Program program = coordinatorProgramService.requireManagedProgram(actorId, programId);
		if (!program.has(ProgramFeature.ISKUR)) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurPeerProgramsOnly"));
		}
		coordinatorProgramService.requireAssigned(actorId, program, ProgramFeature.ISKUR);
		return program;
	}

	private IskurPlacement requireLeader(UUID actorId) {
		IskurPlacement me = interns.currentPlacement(actorId)
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurNotPlaced")));
		if (me.getTeamRole() != IskurTeamRole.LEADER) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.iskurLeadersOnly"));
		}
		return me;
	}

	private record Reviewed(IskurWorkWeek week, IskurPlacement placement, AppUser person) {
	}
}
