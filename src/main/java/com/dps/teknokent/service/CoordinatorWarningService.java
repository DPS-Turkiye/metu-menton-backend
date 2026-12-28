package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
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

import com.dps.teknokent.domain.CoordinatorWarningKind;
import com.dps.teknokent.domain.IskurChannelKind;
import com.dps.teknokent.domain.IskurTeamRole;
import com.dps.teknokent.domain.IskurWorkEntryKind;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramLifecycle;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.HandleCoordinatorWarningRequest;
import com.dps.teknokent.dto.responses.CoordinatorWarningResponse;
import com.dps.teknokent.dto.responses.IskurWeekResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.CoordinatorWarningHandled;
import com.dps.teknokent.entity.IskurChannel;
import com.dps.teknokent.entity.IskurMessage;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurTeam;
import com.dps.teknokent.entity.IskurWorkWeek;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserIdentityRepository;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.CoordinatorMessageRepository;
import com.dps.teknokent.repository.CoordinatorWarningHandledRepository;
import com.dps.teknokent.repository.IskurChannelRepository;
import com.dps.teknokent.repository.IskurMessageRepository;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
import com.dps.teknokent.repository.IskurWorkDayRepository;
import com.dps.teknokent.repository.IskurWorkEntryRepository;
import com.dps.teknokent.repository.IskurWorkWeekRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.PeerDailyReportRepository;
import com.dps.teknokent.repository.PeerMeetingReportRepository;
import com.dps.teknokent.repository.PeerWeeklyReportRepository;
import com.dps.teknokent.repository.UserMoment;
import com.dps.teknokent.util.ProgramCalendar;

import lombok.RequiredArgsConstructor;

/**
 * The coordinator home's "Yardıma ihtiyacı olanlar" (Hocam, 21 Dec): students gone quiet, students missing sessions,
 * İŞKUR interns behind on team hours, and team leaders leaving a member's message unanswered, each measured against
 * its program's own setting. Worked out on read from what is stored; only "handled" marks are kept. A coordinator sees
 * the running programs they run (the İŞKUR part in the units they oversee, as the weekly-log table); an admin sees
 * every one, and only views.
 */
@Service
@RequiredArgsConstructor
public class CoordinatorWarningService {

	/** "Gelmedi" marks count for this long. */
	static final int NO_SHOW_DAYS = 14;
	/** A handled warning stays hidden this long unless it gets worse. */
	static final int HANDLED_DAYS = 7;
	/** Messages older than this are no longer chased: the conversation has moved on or died. */
	static final int UNANSWERED_MAX_DAYS = 30;

	private static final Set<IskurChannelKind> TEAM_CHANNELS = EnumSet.of(IskurChannelKind.TEAM,
			IskurChannelKind.LEADER_DIRECT);

	private final CoordinatorProgramService coordinatorProgramService;
	private final ProgramFeatureAccess featureAccess;
	private final IskurUnitScope unitScope;
	private final PeerReportCalendar calendar;
	private final AppUserRepository users;
	private final AppUserIdentityRepository identities;
	private final MeetingRepository meetings;
	private final MentorshipRequestRepository requests;
	private final PeerDailyReportRepository dailyReports;
	private final PeerWeeklyReportRepository weeklyReports;
	private final PeerMeetingReportRepository meetingReports;
	private final IskurWorkWeekRepository weeks;
	private final IskurWorkDayRepository workDays;
	private final IskurWorkEntryRepository entries;
	private final IskurMessageRepository messages;
	private final IskurChannelRepository channels;
	private final IskurPlacementRepository placements;
	private final IskurTeamRepository teams;
	private final CoordinatorWarningHandledRepository handledMarks;
	private final CoordinatorMessageRepository coordinatorMessages;

	/** The warnings of every program the caller runs, or only of {@code programId}, without the handled ones. */
	@Transactional(readOnly = true)
	public List<CoordinatorWarningResponse> list(UUID actorId, @Nullable UUID programId) {
		AppUser actor = coordinatorProgramService.requireCoordinatorOrAdmin(actorId);
		List<Program> scope = programId == null ? coordinatorProgramService.managedPrograms(actor)
				: List.of(coordinatorProgramService.requireManagedProgram(actorId, programId));
		Instant now = calendar.now();
		List<CoordinatorWarningResponse> warnings = new ArrayList<>();
		scope.forEach(program -> warnings.addAll(of(actor, program, now)));
		if (warnings.isEmpty()) {
			return List.of();
		}
		Map<String, CoordinatorWarningHandled> marks = handledMarks
				.findByProgramIdInAndHandledAtAfter(scope.stream().map(Program::getId).toList(),
						now.minus(HANDLED_DAYS, ChronoUnit.DAYS))
				.stream()
				.collect(Collectors.toMap(mark -> key(mark.getProgramId(), mark.getKind(), mark.getSubjectKey()),
						Function.identity()));
		return warnings.stream()
				.filter(warning -> {
					CoordinatorWarningHandled mark = marks
							.get(key(warning.programId(), warning.kind(), warning.subjectKey()));
					return mark == null || severity(warning) > mark.getSeverity();
				})
				.toList();
	}

	/**
	 * Marks a warning the caller can see as handled, with how bad it is now, for every coordinator of its program. An
	 * admin only views.
	 */
	@Transactional
	public void handle(UUID actorId, HandleCoordinatorWarningRequest request) {
		AppUser actor = coordinatorProgramService.requireCoordinatorOrAdmin(actorId);
		if (actor.has(UserRole.ADMIN)) {
			throw new InvalidRequestException("An admin views the warnings; the program's coordinators handle them.");
		}
		Program program = coordinatorProgramService.requireManagedProgram(actorId, request.programId());
		Instant now = calendar.now();
		CoordinatorWarningResponse warning = of(actor, program, now).stream()
				.filter(candidate -> candidate.kind() == request.kind()
						&& candidate.subjectKey().equals(request.subjectKey()))
				.findFirst()
				.orElseThrow(() -> new ResourceNotFoundException("No such warning: " + request.subjectKey()));
		CoordinatorWarningHandled mark = handledMarks
				.findByProgramIdAndKindAndSubjectKey(program.getId(), request.kind(), request.subjectKey())
				.orElseGet(() -> new CoordinatorWarningHandled(program.getId(), request.kind(), request.subjectKey()));
		mark.setSeverity(severity(warning));
		mark.setHandledBy(actor.getId());
		mark.setHandledAt(now);
		handledMarks.save(mark);
	}

	/** How bad a warning is, for "unless it gets worse": a quiet student only comes back when the week is over. */
	static int severity(CoordinatorWarningResponse warning) {
		return switch (warning.kind()) {
		case INACTIVE_STUDENT -> 0;
		case NO_SHOW, UNANSWERED_MESSAGE -> warning.count();
		case ISKUR_HOURS_BEHIND -> warning.targetMinutes() - warning.loggedMinutes();
		};
	}

	private List<CoordinatorWarningResponse> of(AppUser actor, Program program, Instant now) {
		LocalDate today = calendar.today();
		if (ProgramCalendar.lifecycle(program.getStatus(), program.getStartDate(), today) != ProgramLifecycle.ACTIVE
				|| (program.getEndDate() != null && program.getEndDate().isBefore(today))) {
			return List.of();
		}
		Set<ProgramFeature> runs = featureAccess.of(actor, program);
		boolean peer = program.has(ProgramFeature.PEER_MENTORING) && runs.contains(ProgramFeature.PEER_MENTORING);
		boolean iskur = program.has(ProgramFeature.ISKUR) && runs.contains(ProgramFeature.ISKUR);
		if (!peer && !iskur) {
			return List.of();
		}
		Scope scope = iskur ? new Scope(placements.findByProgramId(program.getId()),
				unitScope.teamsOf(actor.getId(), program.getId())) : Scope.NONE;
		List<CoordinatorWarningResponse> warnings = new ArrayList<>(inactive(program, scope, now));
		if (peer) {
			warnings.addAll(noShows(program, scope, now));
		}
		if (iskur) {
			warnings.addAll(hoursBehind(program, scope));
			warnings.addAll(unanswered(program, scope, now));
		}
		return warnings;
	}

	/**
	 * The program's approved students whose last login or activity is the program's days old or more. Nobody is quiet
	 * from before they could take part: the count starts at the approval and the program's start at the earliest.
	 */
	private List<CoordinatorWarningResponse> inactive(Program program, Scope scope, Instant now) {
		int limit = program.getInactiveAfterDays();
		List<AppUser> students = users
				.findByProgramIdAndPermissionAndStatusOrderByCreatedAtAsc(program.getId(), UserRole.MENTEE,
						UserAccountStatus.APPROVED)
				.stream()
				.filter(student -> scope.sees(student.getId()))
				.toList();
		if (students.isEmpty()) {
			return List.of();
		}
		Instant opened = program.getStartDate() == null ? null : calendar.startOf(program.getStartDate());
		Map<UUID, Instant> last = lastActivity(students.stream().map(AppUser::getId).toList(), now);
		List<CoordinatorWarningResponse> warnings = new ArrayList<>();
		for (AppUser student : students) {
			Instant since = latest(latest(last.get(student.getId()), student.getLastSeenAt()),
					latest(latest(student.getApprovedAt(), student.getCreatedAt()), opened));
			int days = days(since, now);
			if (since != null && days >= limit) {
				warnings.add(warning(CoordinatorWarningKind.INACTIVE_STUDENT, program, student.getId().toString(),
						student, limit, days, 0, null, 0, 0, null, null));
			}
		}
		warnings.sort(Comparator.comparingInt(CoordinatorWarningResponse::days).reversed());
		return warnings;
	}

	/** Students with a peer session marked "Gelmedi" in the last two weeks, most missed first. */
	private List<CoordinatorWarningResponse> noShows(Program program, Scope scope, Instant now) {
		Map<UUID, List<Meeting>> byStudent = meetings
				.findNoShowsSince(List.of(program.getId()), now.minus(NO_SHOW_DAYS, ChronoUnit.DAYS),
						MeetingStatus.CANCELLED)
				.stream()
				.filter(meeting -> takesPart(meeting.getMentorshipRequest().getRequester(), program)
						&& scope.sees(meeting.getMentorshipRequest().getRequester().getId()))
				.collect(Collectors.groupingBy(meeting -> meeting.getMentorshipRequest().getRequester().getId()));
		List<CoordinatorWarningResponse> warnings = new ArrayList<>();
		for (List<Meeting> missed : byStudent.values()) {
			Meeting latest = missed.stream().max(Comparator.comparing(Meeting::getScheduledAt)).orElseThrow();
			AppUser student = latest.getMentorshipRequest().getRequester();
			warnings.add(
					warning(CoordinatorWarningKind.NO_SHOW, program, student.getId() + "/" + latest.getId(), student,
							NO_SHOW_DAYS, days(latest.getScheduledAt(), now), missed.size(), null, 0, 0,
							latest.getMentorshipRequest().getMentor().getFullName(), null));
		}
		warnings.sort(Comparator.comparingInt(CoordinatorWarningResponse::count).reversed()
				.thenComparingInt(CoordinatorWarningResponse::days));
		return warnings;
	}

	/**
	 * The placed interns of the overseen units whose team work logged for last week, sent or not, is under the
	 * program's share of their weekly team target. As in the week tracking, the week someone was placed in counts in
	 * full;
	 * someone placed in a later week, or with no work days set, owed nothing, and so did everyone in a week the program
	 * had not fully reached.
	 */
	private List<CoordinatorWarningResponse> hoursBehind(Program program, Scope scope) {
		LocalDate lastWeek = calendar.weekStartOf(calendar.today()).minusDays(7);
		if (program.getStartDate() != null && program.getStartDate().isAfter(lastWeek)) {
			return List.of();
		}
		record Target(IskurPlacement placement, int minutes) {
		}
		List<Target> owed = new ArrayList<>();
		for (IskurPlacement placement : scope.overseenPlacements()) {
			IskurWeekResponse.Split split = IskurWorkWeekService.split(placement);
			boolean placedLater = calendar.weekStartOf(calendar.dateOf(placement.getPlacedAt())).isAfter(lastWeek);
			if (split != null && split.teamMinutes() > 0 && !placedLater) {
				owed.add(new Target(placement, split.teamMinutes()));
			}
		}
		if (owed.isEmpty()) {
			return List.of();
		}
		Map<UUID, IskurWorkWeek> weekOf = weeks.findByProgramIdAndWeekStartIn(program.getId(), List.of(lastWeek))
				.stream()
				.collect(Collectors.toMap(IskurWorkWeek::getUserId, Function.identity(), (first, second) -> first));
		Map<UUID, Integer> teamMinutes = new HashMap<>();
		if (!weekOf.isEmpty()) {
			entries.findByWeekIdIn(weekOf.values().stream().map(IskurWorkWeek::getId).toList()).stream()
					.filter(line -> line.getKind() == IskurWorkEntryKind.TEAM)
					.forEach(line -> teamMinutes.merge(line.getWeekId(), line.getMinutes(), Integer::sum));
		}
		int percent = program.getIskurHoursMinPercent();
		Map<UUID, AppUser> people = people(owed.stream().map(target -> target.placement().getUserId()).toList(),
				program);
		List<CoordinatorWarningResponse> warnings = new ArrayList<>();
		for (Target target : owed) {
			UUID userId = target.placement().getUserId();
			IskurWorkWeek week = weekOf.get(userId);
			int logged = week == null ? 0 : teamMinutes.getOrDefault(week.getId(), 0);
			AppUser intern = people.get(userId);
			// Whole minutes against a percentage: logged / target < percent / 100, without rounding.
			if (intern != null && logged * 100L < (long) target.minutes() * percent) {
				warnings.add(warning(CoordinatorWarningKind.ISKUR_HOURS_BEHIND, program, userId + "/" + lastWeek,
						intern, percent, 0, 0, lastWeek, logged, target.minutes(), null, null));
			}
		}
		warnings.sort(Comparator.comparingInt(CoordinatorWarningResponse::loggedMinutes));
		return warnings;
	}

	/**
	 * Team channels and members' 1:1s with their leader where the latest messages are a member's, and the first of
	 * them has waited the program's days for a reply. Only a leader or a coordinator writing ends the wait: a message
	 * from someone since moved out of the team, or with no sender left, is not a reply. Each leader who owes the reply
	 * gets a line: every leader of the team for its channel, the
	 * member's own leader for a 1:1.
	 */
	private List<CoordinatorWarningResponse> unanswered(Program program, Scope scope, Instant now) {
		int limit = program.getUnansweredMessageDays();
		// Past the program's days, so a wait at the limit is still loaded whole enough to count.
		Instant floor = now.minus(limit + UNANSWERED_MAX_DAYS, ChronoUnit.DAYS);
		Map<UUID, IskurChannel> open = channels.findByProgramId(program.getId()).stream()
				.filter(channel -> TEAM_CHANNELS.contains(channel.getKind()) && channel.getLastMessageAt() != null
						&& channel.getLastMessageAt().isAfter(floor))
				.collect(Collectors.toMap(IskurChannel::getId, Function.identity()));
		if (open.isEmpty()) {
			return List.of();
		}
		Map<UUID, List<IskurMessage>> recent = new LinkedHashMap<>();
		messages.findByChannelIdInAndCreatedAtAfterOrderByCreatedAtDescIdDesc(open.keySet(), floor)
				.forEach(message -> recent.computeIfAbsent(message.getChannelId(), id -> new ArrayList<>())
						.add(message));
		Set<UUID> writers = recent.values().stream().flatMap(List::stream).map(IskurMessage::getSenderId)
				.filter(Objects::nonNull).collect(Collectors.toSet());
		Map<UUID, AppUser> senders = writers.isEmpty() ? Map.of()
				: users.findAllById(writers).stream().collect(Collectors.toMap(AppUser::getId, Function.identity()));
		record Wait(IskurChannel channel, UUID teamId, List<IskurMessage> run, Set<UUID> owers) {
		}
		List<Wait> waits = new ArrayList<>();
		for (Map.Entry<UUID, List<IskurMessage>> entry : recent.entrySet()) {
			IskurChannel channel = Objects.requireNonNull(open.get(entry.getKey()));
			UUID teamId = teamOf(channel, scope);
			if (teamId == null || !scope.oversees(teamId)) {
				continue;
			}
			Set<UUID> askers;
			if (channel.getKind() == IskurChannelKind.LEADER_DIRECT) {
				IskurPlacement member = channel.getMemberId() == null ? null : scope.placementOf(channel.getMemberId());
				// A member moved to another leader keeps the old 1:1; the old leader owes them nothing any more.
				if (member == null || !Objects.equals(member.getLeaderId(), channel.getLeaderId())) {
					continue;
				}
				askers = Set.of(member.getUserId());
			} else {
				askers = scope.ofTeam(teamId, IskurTeamRole.MEMBER);
			}
			List<IskurMessage> run = new ArrayList<>();
			for (IskurMessage message : entry.getValue()) {
				AppUser sender = message.getSenderId() == null ? null : senders.get(message.getSenderId());
				if (sender != null && askers.contains(sender.getId())) {
					if (takesPart(sender, program)) {
						run.add(message);
					}
				} else if (sender != null && answers(sender, scope)) {
					break;
				}
			}
			if (run.isEmpty() || days(run.getLast().getCreatedAt(), now) < limit) {
				continue;
			}
			Set<UUID> owers = channel.getKind() == IskurChannelKind.LEADER_DIRECT
					? (channel.getLeaderId() == null ? Set.of() : Set.of(channel.getLeaderId()))
					: scope.ofTeam(teamId, IskurTeamRole.LEADER);
			if (!owers.isEmpty()) {
				waits.add(new Wait(channel, teamId, run, owers));
			}
		}
		if (waits.isEmpty()) {
			return List.of();
		}
		Map<UUID, AppUser> leaders = people(waits.stream().flatMap(wait -> wait.owers().stream()).toList(), program);
		Map<UUID, String> teamNames = teams.findByProgramIdOrderBySortOrderAscCreatedAtAsc(program.getId()).stream()
				.collect(Collectors.toMap(IskurTeam::getId, IskurTeam::getName));
		List<CoordinatorWarningResponse> warnings = new ArrayList<>();
		for (Wait wait : waits) {
			IskurMessage first = wait.run().getLast();
			AppUser asker = Objects.requireNonNull(senders.get(first.getSenderId()));
			for (UUID owerId : wait.owers()) {
				AppUser leader = leaders.get(owerId);
				if (leader != null) {
					warnings.add(warning(CoordinatorWarningKind.UNANSWERED_MESSAGE, program,
							wait.channel().getId() + "/" + owerId + "/" + first.getId(), leader, limit,
							days(first.getCreatedAt(), now),
							wait.run().size(), null, 0, 0, asker.getFullName(),
							teamNames.get(wait.teamId())));
				}
			}
		}
		warnings.sort(Comparator.comparingInt(CoordinatorWarningResponse::days).reversed());
		return warnings;
	}

	private static boolean answers(AppUser sender, Scope scope) {
		IskurPlacement placement = scope.placementOf(sender.getId());
		return (placement != null && placement.getTeamRole() == IskurTeamRole.LEADER)
				|| sender.has(UserRole.COORDINATOR) || sender.has(UserRole.ADMIN);
	}

	/** The team a channel belongs to: its own, or for a 1:1 the member's team. */
	private static @Nullable UUID teamOf(IskurChannel channel, Scope scope) {
		if (channel.getTeamId() != null) {
			return channel.getTeamId();
		}
		IskurPlacement member = channel.getMemberId() == null ? null : scope.placementOf(channel.getMemberId());
		return member == null ? null : member.getTeamId();
	}

	/**
	 * Each student's latest sign of life: an institution login, a peer session that took place, a request, a report
	 * started or sent, a weekly log started, saved or sent, an İŞKUR message, a message to a coordinator.
	 */
	private Map<UUID, Instant> lastActivity(Collection<UUID> ids, Instant now) {
		Map<UUID, Instant> last = new HashMap<>();
		List<List<UserMoment>> sources = List.of(
				identities.lastLoginOf(ids),
				meetings.lastSessionAsMenteeOf(ids, now, MeetingStatus.CANCELLED),
				meetings.lastSessionAsMentorOf(ids, now, MeetingStatus.CANCELLED),
				requests.lastRequestOf(ids),
				dailyReports.lastReportOf(ids),
				weeklyReports.lastReportOf(ids),
				meetingReports.lastReportOf(ids),
				weeks.lastWeekActivityOf(ids),
				workDays.lastDaySentOf(ids),
				entries.lastEntryOf(ids),
				messages.lastMessageOf(ids),
				coordinatorMessages.lastMessageOf(ids));
		sources.forEach(moments -> moments.forEach(moment -> {
			if (moment.at() != null) {
				last.merge(moment.userId(), moment.at(), (a, b) -> a.isAfter(b) ? a : b);
			}
		}));
		return last;
	}

	/** Those of {@code ids} who still take part in the program. */
	private Map<UUID, AppUser> people(Collection<UUID> ids, Program program) {
		return ids.isEmpty() ? Map.of()
				: users.findAllById(ids).stream().filter(person -> takesPart(person, program))
						.collect(Collectors.toMap(AppUser::getId, Function.identity()));
	}

	/** A deleted, rejected or moved account keeps its records, but nobody can help or write to it any more. */
	private static boolean takesPart(AppUser person, Program program) {
		return person.getStatus() == UserAccountStatus.APPROVED && program.getId().equals(person.getProgramId());
	}

	private static CoordinatorWarningResponse warning(CoordinatorWarningKind kind, Program program, String subjectKey,
			AppUser person, int threshold, int days, int count, @Nullable LocalDate weekStart, int loggedMinutes,
			int targetMinutes, @Nullable String relatedName, @Nullable String teamName) {
		return new CoordinatorWarningResponse(kind, program.getId(), program.getName(), subjectKey,
				new CoordinatorWarningResponse.Person(person.getId(), person.getFullName()), threshold, days, count,
				weekStart, loggedMinutes, targetMinutes, relatedName, teamName);
	}

	private static @Nullable Instant latest(@Nullable Instant a, @Nullable Instant b) {
		if (a == null) {
			return b;
		}
		return b == null || a.isAfter(b) ? a : b;
	}

	private static int days(@Nullable Instant since, Instant now) {
		return since == null ? 0 : (int) Math.max(0, Duration.between(since, now).toDays());
	}

	private static String key(UUID programId, CoordinatorWarningKind kind, String subjectKey) {
		return programId + "|" + kind + "|" + subjectKey;
	}

	/**
	 * A program's İŞKUR placements and the teams the caller oversees. A student placed in a team outside them is not
	 * the caller's to see; one not placed (or a program without İŞKUR for the caller) is.
	 */
	private record Scope(Map<UUID, IskurPlacement> byUser, Predicate<UUID> oversees) {

		static final Scope NONE = new Scope(Map.of(), teamId -> true);

		Scope(List<IskurPlacement> placed, Predicate<UUID> oversees) {
			this(placed.stream().collect(Collectors.toMap(IskurPlacement::getUserId, Function.identity(),
					(first, second) -> first)), oversees);
		}

		boolean sees(UUID userId) {
			IskurPlacement placement = byUser.get(userId);
			return placement == null || oversees.test(placement.getTeamId());
		}

		boolean oversees(UUID teamId) {
			return oversees.test(teamId);
		}

		@Nullable
		IskurPlacement placementOf(UUID userId) {
			return byUser.get(userId);
		}

		List<IskurPlacement> overseenPlacements() {
			return byUser.values().stream().filter(placement -> oversees.test(placement.getTeamId())).toList();
		}

		Set<UUID> ofTeam(UUID teamId, IskurTeamRole role) {
			return byUser.values().stream()
					.filter(placement -> teamId.equals(placement.getTeamId()) && placement.getTeamRole() == role)
					.map(IskurPlacement::getUserId)
					.collect(Collectors.toSet());
		}
	}
}
