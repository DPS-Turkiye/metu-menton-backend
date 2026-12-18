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
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.IskurTeamRole;
import com.dps.teknokent.domain.IskurWeekReviewerKind;
import com.dps.teknokent.domain.IskurWeekStatus;
import com.dps.teknokent.domain.IskurWeekTrackingState;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.dto.responses.IskurWeekSummaryResponse;
import com.dps.teknokent.dto.responses.IskurWeekTrackingResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurTeam;
import com.dps.teknokent.entity.IskurWorkWeek;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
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
					week(placement, snapshot.weekOf(person.getId(), snapshot.thisWeek()), snapshot.thisWeek(), people,
							now),
					week(placement, snapshot.weekOf(person.getId(), snapshot.lastWeek()), snapshot.lastWeek(), people,
							now)));
		}
		Map<UUID, Integer> teamOrder = new HashMap<>();
		snapshot.teamList().forEach(team -> teamOrder.put(team.getId(), teamOrder.size()));
		rows.sort(Comparator
				.comparing(
						(IskurWeekTrackingResponse.Row row) -> teamOrder.getOrDefault(row.teamId(), Integer.MAX_VALUE))
				.thenComparing(IskurWeekTrackingResponse.Row::fullName, collator));

		List<IskurWeekTrackingResponse.OlderWeek> older = new ArrayList<>();
		for (IskurWorkWeek week : snapshot.olderWaiting()) {
			AppUser person = people.get(week.getUserId());
			IskurPlacement placement = snapshot.placementOf(week.getUserId());
			Instant submittedAt = week.getSubmittedAt();
			if (person == null || placement == null || submittedAt == null) {
				continue;
			}
			Set<UUID> reviewerIds = snapshot.reviewersOf(placement);
			older.add(new IskurWeekTrackingResponse.OlderWeek(week.getId(), person.getId(), person.getFullName(),
					week.getWeekStart(), submittedAt, waitedDays(submittedAt, now), kindOf(reviewerIds),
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

	/** The placed interns who owe {@code monday}'s week: nothing sent yet, and placed by then. */
	List<IskurPlacement> notSent(Snapshot snapshot, LocalDate monday) {
		return snapshot.placed().stream()
				.filter(placement -> expected(placement, monday))
				.filter(placement -> {
					IskurWorkWeek week = snapshot.weekOf(placement.getUserId(), monday);
					return week == null || week.getStatus() == IskurWeekStatus.DRAFT;
				})
				.toList();
	}

	/** Every sent week of the program still waiting for a decision after the allowed days. */
	List<IskurWorkWeek> waitingLong(Snapshot snapshot, Instant now) {
		return snapshot.waiting().stream()
				.filter(week -> week.getSubmittedAt() != null
						&& waitedDays(week.getSubmittedAt(), now) >= settings.waitDays())
				.filter(week -> snapshot.placementOf(week.getUserId()) != null)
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
		List<IskurWorkWeek> waiting = weeks.findByProgramIdAndStatus(programId, IskurWeekStatus.SUBMITTED).stream()
				.filter(week -> placedIds.contains(week.getUserId()))
				.toList();
		Set<UUID> ids = new HashSet<>();
		placed.forEach(placement -> ids.add(placement.getUserId()));
		recent.values().forEach(week -> {
			if (week.getDecidedBy() != null) {
				ids.add(week.getDecidedBy());
			}
		});
		Map<UUID, AppUser> people = ids.isEmpty() ? Map.of()
				: users.findAllById(ids).stream().collect(Collectors.toMap(AppUser::getId, Function.identity()));
		Map<UUID, IskurPlacement> byUser = placed.stream()
				.collect(Collectors.toMap(IskurPlacement::getUserId, Function.identity(), (first, second) -> first));
		return new Snapshot(thisWeek, lastWeek, placed, byUser, byTeam, teamList, recent, waiting, people);
	}

	private IskurWeekTrackingResponse.Week week(IskurPlacement placement, @Nullable IskurWorkWeek week,
			LocalDate monday, Map<UUID, AppUser> people, Instant now) {
		if (!expected(placement, monday)) {
			return new IskurWeekTrackingResponse.Week(IskurWeekTrackingState.NOT_EXPECTED, null, null, 0, null, null,
					false);
		}
		if (week == null || week.getStatus() == IskurWeekStatus.DRAFT) {
			return new IskurWeekTrackingResponse.Week(IskurWeekTrackingState.NOT_SENT, null, null, 0, null, null,
					false);
		}
		Instant submittedAt = week.getSubmittedAt();
		UUID decidedById = week.getDecidedBy();
		AppUser decider = decidedById == null ? null : people.get(decidedById);
		IskurWeekTrackingState state = switch (week.getStatus()) {
		case SUBMITTED -> IskurWeekTrackingState.WAITING;
		case APPROVED -> IskurWeekTrackingState.APPROVED;
		case REVISION_REQUESTED -> IskurWeekTrackingState.REVISION_REQUESTED;
		case REJECTED -> IskurWeekTrackingState.REJECTED;
		case DRAFT -> IskurWeekTrackingState.NOT_SENT;
		};
		int waited = state == IskurWeekTrackingState.WAITING && submittedAt != null ? waitedDays(submittedAt, now) : 0;
		return new IskurWeekTrackingResponse.Week(state, week.getId(), submittedAt, waited,
				decider == null ? null : new IskurWeekTrackingResponse.Person(decider.getId(), decider.getFullName()),
				week.getDecidedAt(), week.getObjection() != null);
	}

	/** A week from before the intern's placement week is not theirs to send. */
	private boolean expected(IskurPlacement placement, LocalDate monday) {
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

	/** One program's placements, teams and weeks, read once. */
	record Snapshot(LocalDate thisWeek, LocalDate lastWeek, List<IskurPlacement> placed,
			Map<UUID, IskurPlacement> byUser, Map<UUID, List<IskurPlacement>> byTeam, List<IskurTeam> teamList,
			Map<String, IskurWorkWeek> recent,
			List<IskurWorkWeek> waiting, Map<UUID, AppUser> people) {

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
		List<IskurWorkWeek> olderWaiting() {
			return waiting.stream().filter(week -> week.getWeekStart().isBefore(lastWeek)).toList();
		}
	}
}
