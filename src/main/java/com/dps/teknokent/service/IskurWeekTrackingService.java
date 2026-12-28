package com.dps.teknokent.service;

import java.text.Collator;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.IskurReportFrequency;
import com.dps.teknokent.domain.IskurTeamRole;
import com.dps.teknokent.domain.IskurWeekReviewerKind;
import com.dps.teknokent.domain.IskurWeekStatus;
import com.dps.teknokent.domain.IskurWeekTrackingState;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.dto.responses.IskurDayCounts;
import com.dps.teknokent.dto.responses.IskurWeekSummaryResponse;
import com.dps.teknokent.dto.responses.IskurWeekTrackingResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurTeam;
import com.dps.teknokent.entity.IskurWorkDay;
import com.dps.teknokent.entity.IskurWorkEntry;
import com.dps.teknokent.entity.IskurWorkWeek;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurReportFrequencyRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
import com.dps.teknokent.repository.IskurWorkDayRepository;
import com.dps.teknokent.repository.IskurWorkEntryRepository;
import com.dps.teknokent.repository.IskurWorkWeekRepository;

import lombok.RequiredArgsConstructor;

/**
 * How the coordinators follow the weekly logs (18 Dec): who has not sent a week, which sent weeks wait and on whom,
 * and what the reviewers decided. Everything is worked out from the weeks and the placements as they are now, so a
 * week's reviewer follows the current rule ({@link IskurLeaderReviewService#reviewersOf}) without a stored copy.
 */
@Service
@RequiredArgsConstructor
public class IskurWeekTrackingService {

	private static final Locale TR = Locale.forLanguageTag("tr");

	private final IskurLeaderReviewService reviews;
	private final IskurPlacementRepository placements;
	private final IskurTeamRepository teams;
	private final IskurWorkWeekRepository weeks;
	private final AppUserRepository users;
	private final CoordinatorProgramService coordinatorProgramService;
	private final ProgramFeatureAccess featureAccess;
	private final PeerReportCalendar calendar;
	private final IskurWeekReminderSettings settings;
	private final IskurUnitScope unitScope;
	private final IskurReportFrequencyRepository frequencies;
	private final IskurWorkDayRepository workDays;
	private final IskurWorkEntryRepository entries;

	/** The İŞKUR tab's table for one program the caller coordinates with İŞKUR: the units they oversee. */
	@Transactional(readOnly = true)
	public IskurWeekTrackingResponse tracking(UUID actorId, UUID programId) {
		Program program = reviews.requireCoordinated(actorId, programId);
		Snapshot snapshot = snapshot(program.getId(), unitScope.teamsOf(actorId, program.getId()));
		Instant now = calendar.now();
		Map<UUID, AppUser> people = snapshot.people();
		Collator collator = Collator.getInstance(TR);

		List<IskurWeekTrackingResponse.Row> rows = new ArrayList<>();
		Set<UUID> leaderIds = new HashSet<>();
		for (IskurPlacement placement : snapshot.placed()) {
			AppUser person = people.get(placement.getUserId());
			if (person == null) {
				continue;
			}
			if (placement.getTeamRole() == IskurTeamRole.LEADER) {
				leaderIds.add(person.getId());
			}
			Set<UUID> reviewerIds = snapshot.reviewersOf(placement);
			rows.add(new IskurWeekTrackingResponse.Row(person.getId(), person.getFullName(), placement.getTeamId(),
					placement.getTeamRole(), kindOf(reviewerIds), persons(reviewerIds, people, collator),
					week(placement, snapshot, snapshot.thisWeek(), now),
					week(placement, snapshot, snapshot.lastWeek(), now)));
		}
		Map<UUID, Integer> teamOrder = new HashMap<>();
		snapshot.teamList().forEach(team -> teamOrder.put(team.getId(), teamOrder.size()));
		rows.sort(Comparator
				.comparing(
						(IskurWeekTrackingResponse.Row row) -> teamOrder.getOrDefault(row.teamId(), Integer.MAX_VALUE))
				.thenComparing(IskurWeekTrackingResponse.Row::fullName, collator));

		List<IskurWeekTrackingResponse.OlderWeek> older = new ArrayList<>();
		for (Waiting waiting : snapshot.olderWaiting()) {
			IskurWorkWeek week = waiting.week();
			AppUser person = people.get(week.getUserId());
			IskurPlacement placement = snapshot.placementOf(week.getUserId());
			if (person == null || placement == null) {
				continue;
			}
			Set<UUID> reviewerIds = snapshot.reviewersOf(placement);
			older.add(new IskurWeekTrackingResponse.OlderWeek(week.getId(), person.getId(), person.getFullName(),
					week.getWeekStart(), waiting.since(), waitedDays(waiting.since(), now), kindOf(reviewerIds),
					persons(reviewerIds, people, collator)));
		}
		older.sort(Comparator.comparing(IskurWeekTrackingResponse.OlderWeek::submittedAt));

		return new IskurWeekTrackingResponse(snapshot.thisWeek(), snapshot.lastWeek(), settings.waitDays(),
				snapshot.teamList().stream()
						.map(team -> new IskurWeekTrackingResponse.Team(team.getId(), team.getName()))
						.toList(),
				persons(leaderIds, people, collator), rows, older);
	}

	/**
	 * The home box: one line per running İŞKUR program the caller runs (an admin: every one), or only
	 * {@code programId} when given, counting the units the caller oversees. Programs where nobody is placed in those
	 * units yet are left out.
	 */
	@Transactional(readOnly = true)
	public List<IskurWeekSummaryResponse> summary(UUID actorId, @Nullable UUID programId) {
		AppUser actor = coordinatorProgramService.requireCoordinatorOrAdmin(actorId);
		List<Program> scope = programId == null ? coordinatorProgramService.managedPrograms(actor)
				: List.of(coordinatorProgramService.requireManagedProgram(actorId, programId));
		Instant now = calendar.now();
		List<IskurWeekSummaryResponse> lines = new ArrayList<>();
		for (Program program : scope) {
			if (program.getStatus() != ProgramStatus.ACTIVE || !program.has(ProgramFeature.ISKUR)
					|| !featureAccess.of(actor, program).contains(ProgramFeature.ISKUR)) {
				continue;
			}
			Snapshot snapshot = snapshot(program.getId(), unitScope.teamsOf(actorId, program.getId()));
			if (snapshot.placed().isEmpty()) {
				continue;
			}
			lines.add(new IskurWeekSummaryResponse(program.getId(), program.getName(), snapshot.lastWeek(),
					notSent(snapshot, snapshot.lastWeek()).size(), waitingLong(snapshot, now).size(),
					settings.waitDays()));
		}
		return lines;
	}

	/**
	 * The placed interns who owe {@code monday}'s log, and were placed by then: the week is not sent yet, or in a
	 * "daily" program a day with logged work is not.
	 */
	List<IskurPlacement> notSent(Snapshot snapshot, LocalDate monday) {
		return snapshot.placed().stream()
				.filter(placement -> expected(placement, monday))
				.filter(placement -> {
					IskurWorkWeek week = snapshot.weekOf(placement.getUserId(), monday);
					if (snapshot.timeline().on(monday) == IskurReportFrequency.DAILY) {
						return week != null && snapshot.missedOf(week) > 0;
					}
					return week == null || week.getStatus() == IskurWeekStatus.DRAFT;
				})
				.toList();
	}

	/** Every sent week, or week with a sent day, still waiting for a decision after the allowed days. */
	List<Waiting> waitingLong(Snapshot snapshot, Instant now) {
		return snapshot.waiting().stream()
				.filter(waiting -> waitedDays(waiting.since(), now) >= settings.waitDays())
				.filter(waiting -> snapshot.placementOf(waiting.week().getUserId()) != null)
				.toList();
	}

	Snapshot snapshot(UUID programId) {
		return snapshot(programId, teamId -> true);
	}

	/** The program as it is now, cut to the teams {@code overseen} keeps. */
	private Snapshot snapshot(UUID programId, Predicate<UUID> overseen) {
		LocalDate thisWeek = calendar.weekStartOf(calendar.today());
		LocalDate lastWeek = thisWeek.minusDays(7);
		List<IskurPlacement> placed = placements.findByProgramId(programId).stream()
				.filter(placement -> overseen.test(placement.getTeamId()))
				.toList();
		List<IskurTeam> teamList = teams.findByProgramIdOrderBySortOrderAscCreatedAtAsc(programId).stream()
				.filter(team -> overseen.test(team.getId()))
				.toList();
		Map<UUID, List<IskurPlacement>> byTeam = placed.stream()
				.collect(Collectors.groupingBy(IskurPlacement::getTeamId));
		Map<String, IskurWorkWeek> recent = new HashMap<>();
		Set<UUID> placedIds = placed.stream().map(IskurPlacement::getUserId).collect(Collectors.toSet());
		weeks.findByProgramIdAndWeekStartIn(programId, List.of(thisWeek, lastWeek)).stream()
				.filter(week -> placedIds.contains(week.getUserId()))
				.forEach(week -> recent.put(key(week.getUserId(), week.getWeekStart()), week));
		IskurReportTimeline timeline = IskurReportTimeline.of(frequencies, programId);
		List<Waiting> waiting = new ArrayList<>();
		weeks.findByProgramIdAndStatus(programId, IskurWeekStatus.SUBMITTED)
				.forEach(week -> waiting.add(new Waiting(week, null, Objects.requireNonNull(week.getSubmittedAt()))));
		waiting.addAll(waitingDays(programId, timeline));
		waiting.removeIf(found -> !placedIds.contains(found.week().getUserId()));
		Map<UUID, List<IskurWorkDay>> sentDays = new HashMap<>();
		Map<UUID, Integer> missed = new HashMap<>();
		List<IskurWorkWeek> byDay = recent.values().stream()
				.filter(week -> timeline.on(week.getWeekStart()).sendsDays())
				.toList();
		if (!byDay.isEmpty()) {
			List<UUID> weekIds = byDay.stream().map(IskurWorkWeek::getId).toList();
			workDays.findByWeekIdInOrderByWorkDateAsc(weekIds)
					.forEach(day -> sentDays.computeIfAbsent(day.getWeekId(), id -> new ArrayList<>()).add(day));
			missed.putAll(missedDays(weekIds, sentDays));
		}
		Set<UUID> ids = new HashSet<>();
		placed.forEach(placement -> ids.add(placement.getUserId()));
		recent.values().forEach(week -> {
			if (week.getDecidedBy() != null) {
				ids.add(week.getDecidedBy());
			}
		});
		sentDays.values().stream().flatMap(List::stream).map(IskurWorkDay::getDecidedBy).filter(Objects::nonNull)
				.forEach(ids::add);
		Map<UUID, AppUser> people = ids.isEmpty() ? Map.of()
				: users.findAllById(ids).stream().collect(Collectors.toMap(AppUser::getId, Function.identity()));
		Map<UUID, IskurPlacement> byUser = placed.stream()
				.collect(Collectors.toMap(IskurPlacement::getUserId, Function.identity(), (first, second) -> first));
		return new Snapshot(thisWeek, lastWeek, placed, byUser, byTeam, teamList, recent, waiting, people,
				timeline, sentDays, missed);
	}

	/** The weeks of "daily" programs with a day waiting for a decision, each since its longest waiting day. */
	private List<Waiting> waitingDays(UUID programId, IskurReportTimeline timeline) {
		Map<UUID, IskurWorkDay> longest = workDays.findByProgramIdAndStatus(programId, IskurWeekStatus.SUBMITTED)
				.stream()
				.collect(Collectors.toMap(IskurWorkDay::getWeekId, Function.identity(),
						BinaryOperator.minBy(Comparator.comparing(IskurWorkDay::getSubmittedAt)
								.thenComparing(IskurWorkDay::getWorkDate))));
		return longest.isEmpty() ? List.of()
				: weeks.findAllById(longest.keySet()).stream()
						// In "both" a sent day waits for nobody.
						.filter(week -> timeline.on(week.getWeekStart()) == IskurReportFrequency.DAILY)
						.map(week -> {
							IskurWorkDay day = Objects.requireNonNull(longest.get(week.getId()));
							return new Waiting(week, day.getWorkDate(), day.getSubmittedAt());
						})
						.toList();
	}

	/**
	 * How many days of each week are over, have saved lines and were not sent. shortcut: a day with only peer meetings
	 * is
	 * not counted here (the reviewer's page and the reminders do), add a batched tally if the coordinators need it.
	 */
	private Map<UUID, Integer> missedDays(List<UUID> weekIds, Map<UUID, List<IskurWorkDay>> sentDays) {
		LocalDate today = calendar.today();
		Map<UUID, Set<LocalDate>> logged = entries.findByWeekIdIn(weekIds).stream()
				.filter(line -> line.getEntryDate().isBefore(today))
				.collect(Collectors.groupingBy(IskurWorkEntry::getWeekId,
						Collectors.mapping(IskurWorkEntry::getEntryDate, Collectors.toSet())));
		Map<UUID, Integer> missed = new HashMap<>();
		logged.forEach((weekId, dates) -> {
			sentDays.getOrDefault(weekId, List.of()).forEach(day -> dates.remove(day.getWorkDate()));
			missed.put(weekId, dates.size());
		});
		return missed;
	}

	private IskurWeekTrackingResponse.Week week(IskurPlacement placement, Snapshot snapshot, LocalDate monday,
			Instant now) {
		Map<UUID, AppUser> people = snapshot.people();
		IskurWorkWeek week = snapshot.weekOf(placement.getUserId(), monday);
		if (!expected(placement, monday)) {
			return new IskurWeekTrackingResponse.Week(IskurWeekTrackingState.NOT_EXPECTED, null, null, 0, null, null,
					false, null);
		}
		IskurReportFrequency frequency = snapshot.timeline().on(monday);
		List<IskurWorkDay> sentDays = week == null ? List.of() : snapshot.sentDaysOf(week);
		IskurDayCounts days = !frequency.sendsDays() ? null
				: IskurDayLog.counts(sentDays, frequency == IskurReportFrequency.DAILY,
						week == null ? 0 : snapshot.missedOf(week));
		if (week != null && frequency == IskurReportFrequency.DAILY && !sentDays.isEmpty()) {
			return dailyWeek(week, sentDays, days, people, now);
		}
		if (week == null || week.getStatus() == IskurWeekStatus.DRAFT) {
			// In "both" the sent days can be read before the week is.
			return new IskurWeekTrackingResponse.Week(IskurWeekTrackingState.NOT_SENT,
					week == null || sentDays.isEmpty() ? null : week.getId(), null, 0, null, null, false, days);
		}
		Instant submittedAt = week.getSubmittedAt();
		UUID decidedById = week.getDecidedBy();
		AppUser decider = decidedById == null ? null : people.get(decidedById);
		IskurWeekTrackingState state = stateOf(week.getStatus());
		int waited = state == IskurWeekTrackingState.WAITING && submittedAt != null ? waitedDays(submittedAt, now) : 0;
		return new IskurWeekTrackingResponse.Week(state, week.getId(), submittedAt, waited,
				decider == null ? null : new IskurWeekTrackingResponse.Person(decider.getId(), decider.getFullName()),
				week.getDecidedAt(), week.getObjection() != null, days);
	}

	/** A "daily" week, told by its sent days. */
	private static IskurWeekTrackingResponse.Week dailyWeek(IskurWorkWeek week, List<IskurWorkDay> sentDays,
			@Nullable IskurDayCounts counts, Map<UUID, AppUser> people, Instant now) {
		IskurWeekTrackingState state = stateOf(Objects.requireNonNull(IskurDayLog.standing(sentDays)));
		Instant waitingSince = sentDays.stream()
				.filter(day -> day.getStatus() == IskurWeekStatus.SUBMITTED)
				.map(IskurWorkDay::getSubmittedAt)
				.min(Comparator.naturalOrder())
				.orElse(null);
		IskurWorkDay lastDecided = sentDays.stream()
				.filter(day -> day.getDecidedAt() != null)
				.max(Comparator.comparing(IskurWorkDay::getDecidedAt))
				.orElse(null);
		UUID decidedById = lastDecided == null ? null : lastDecided.getDecidedBy();
		AppUser decider = decidedById == null ? null : people.get(decidedById);
		return new IskurWeekTrackingResponse.Week(state, week.getId(),
				waitingSince != null ? waitingSince : IskurDayLog.lastSent(sentDays),
				waitingSince == null ? 0 : waitedDays(waitingSince, now),
				decider == null ? null : new IskurWeekTrackingResponse.Person(decider.getId(), decider.getFullName()),
				lastDecided == null ? null : lastDecided.getDecidedAt(),
				sentDays.stream().anyMatch(day -> day.getObjection() != null), counts);
	}

	private static IskurWeekTrackingState stateOf(IskurWeekStatus status) {
		return switch (status) {
		case SUBMITTED -> IskurWeekTrackingState.WAITING;
		case APPROVED -> IskurWeekTrackingState.APPROVED;
		case REVISION_REQUESTED -> IskurWeekTrackingState.REVISION_REQUESTED;
		case REJECTED -> IskurWeekTrackingState.REJECTED;
		case DRAFT -> IskurWeekTrackingState.NOT_SENT;
		};
	}

	/** A week from before the intern's placement week is not theirs to send. */
	boolean expected(IskurPlacement placement, LocalDate monday) {
		return !monday.isBefore(calendar.weekStartOf(calendar.dateOf(placement.getPlacedAt())));
	}

	static int waitedDays(Instant submittedAt, Instant now) {
		return (int) Math.max(0, Duration.between(submittedAt, now).toDays());
	}

	private static IskurWeekReviewerKind kindOf(Set<UUID> reviewerIds) {
		return reviewerIds.isEmpty() ? IskurWeekReviewerKind.COORDINATOR : IskurWeekReviewerKind.LEADER;
	}

	private static List<IskurWeekTrackingResponse.Person> persons(Set<UUID> ids, Map<UUID, AppUser> people,
			Collator collator) {
		return ids.stream()
				.map(people::get)
				.filter(Objects::nonNull)
				.map(person -> new IskurWeekTrackingResponse.Person(person.getId(), person.getFullName()))
				.sorted(Comparator.comparing(IskurWeekTrackingResponse.Person::fullName, collator))
				.toList();
	}

	private static String key(UUID userId, LocalDate monday) {
		return userId + "/" + monday;
	}

	/** A week with something its reviewer has not decided on, and since when; {@code day} in a "daily" program. */
	record Waiting(IskurWorkWeek week, @Nullable LocalDate day, Instant since) {
	}

	/** One program's placements, teams and weeks, read once. {@code sentDays} and {@code missed} go by week id. */
	record Snapshot(LocalDate thisWeek, LocalDate lastWeek, List<IskurPlacement> placed,
			Map<UUID, IskurPlacement> byUser, Map<UUID, List<IskurPlacement>> byTeam, List<IskurTeam> teamList,
			Map<String, IskurWorkWeek> recent,
			List<Waiting> waiting, Map<UUID, AppUser> people, IskurReportTimeline timeline,
			Map<UUID, List<IskurWorkDay>> sentDays, Map<UUID, Integer> missed) {

		List<IskurWorkDay> sentDaysOf(IskurWorkWeek week) {
			return sentDays.getOrDefault(week.getId(), List.of());
		}

		int missedOf(IskurWorkWeek week) {
			return missed.getOrDefault(week.getId(), 0);
		}

		@Nullable
		IskurWorkWeek weekOf(UUID userId, LocalDate monday) {
			return recent.get(key(userId, monday));
		}

		@Nullable
		IskurPlacement placementOf(UUID userId) {
			return byUser.get(userId);
		}

		Set<UUID> reviewersOf(IskurPlacement placement) {
			return IskurLeaderReviewService.reviewersOf(placement,
					byTeam.getOrDefault(placement.getTeamId(), List.of()));
		}

		/** The sent weeks still waiting from before last week, oldest first. */
		List<Waiting> olderWaiting() {
			return waiting.stream().filter(found -> found.week().getWeekStart().isBefore(lastWeek)).toList();
		}
	}
}
