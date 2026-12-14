package com.dps.teknokent.service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.IskurGroupTaskScope;
import com.dps.teknokent.domain.IskurTeamRole;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.dto.requests.IskurGroupTaskDoneRequest;
import com.dps.teknokent.dto.requests.IskurGroupTaskRequest;
import com.dps.teknokent.dto.responses.IskurGroupTasksResponse;
import com.dps.teknokent.dto.responses.IskurTeamGroupTasksResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurGroupTask;
import com.dps.teknokent.entity.IskurGroupTaskCompletion;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurTask;
import com.dps.teknokent.entity.IskurTeam;
import com.dps.teknokent.entity.IskurUnit;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurGroupTaskCompletionRepository;
import com.dps.teknokent.repository.IskurGroupTaskRepository;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurTaskRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
import com.dps.teknokent.repository.IskurUnitRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

/**
 * The coordinator's tasks of the week for a unit or a team (Arya, 7 Dec 2026). Any coordinator of the program sets
 * them; they land with the team leaders, who split them into person tasks with "Görev ata" and mark them done for their
 * own team. Only the person tasks count toward anyone's team time, so the same work is never counted twice. A task
 * belongs to one week; a past week stays as a record and is no longer changed.
 */
@Service
public class IskurGroupTaskService {

	private static final Pattern HTTPS_LINK = Pattern.compile("^https://\\S+$");
	private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
	/** A long title is cut in the notification, so a long coordinator name cannot push the body past its column. */
	private static final int NOTIFIED_TITLE_MAX = 100;
	private static final String TEAM_HREF = "/student/team";
	/** As far ahead as person tasks may be due: the trial weeks plus a margin. */
	static final int MAX_WEEKS_AHEAD = 8;

	private final IskurWorkspaceService workspace;
	private final IskurInternService interns;
	private final IskurGroupTaskRepository groupTasks;
	private final IskurGroupTaskCompletionRepository completions;
	private final IskurUnitRepository units;
	private final IskurTeamRepository teams;
	private final IskurPlacementRepository placements;
	private final IskurTaskRepository tasks;
	private final AppUserRepository users;
	private final ProgramRepository programs;
	private final NotificationService notifications;
	private final Clock clock;

	@Autowired
	public IskurGroupTaskService(IskurWorkspaceService workspace, IskurInternService interns,
			IskurGroupTaskRepository groupTasks, IskurGroupTaskCompletionRepository completions,
			IskurUnitRepository units, IskurTeamRepository teams, IskurPlacementRepository placements,
			IskurTaskRepository tasks, AppUserRepository users, ProgramRepository programs,
			NotificationService notifications) {
		this(workspace, interns, groupTasks, completions, units, teams, placements, tasks, users, programs,
				notifications, Clock.systemUTC());
	}

	IskurGroupTaskService(IskurWorkspaceService workspace, IskurInternService interns,
			IskurGroupTaskRepository groupTasks, IskurGroupTaskCompletionRepository completions,
			IskurUnitRepository units, IskurTeamRepository teams, IskurPlacementRepository placements,
			IskurTaskRepository tasks, AppUserRepository users, ProgramRepository programs,
			NotificationService notifications, Clock clock) {
		this.workspace = workspace;
		this.interns = interns;
		this.groupTasks = groupTasks;
		this.completions = completions;
		this.units = units;
		this.teams = teams;
		this.placements = placements;
		this.tasks = tasks;
		this.users = users;
		this.programs = programs;
		this.notifications = notifications;
		this.clock = clock;
	}

	// ---- The coordinator's side ----

	/** The program's tasks of one week; {@code weekStart} null means this week. */
	@Transactional(readOnly = true)
	public IskurGroupTasksResponse list(UUID actorId, UUID programId, @Nullable LocalDate weekStart) {
		Program program = workspace.requireProgram(actorId, programId);
		return build(program, weekStart == null ? mondayOf(today()) : requireMonday(weekStart));
	}

	/** A new task of the week; the leaders of every team it reaches are told. */
	@Transactional
	public IskurGroupTasksResponse create(UUID actorId, UUID programId, IskurGroupTaskRequest request) {
		Program program = workspace.requireEditable(actorId, programId);
		LocalDate monday = requireOpenWeek(request.weekStart());
		Target target = requireTarget(program, request.scope(), request.targetId());
		IskurTeam team = target.team();
		IskurGroupTask task = new IskurGroupTask(program.getId(), request.scope(), target.unit().getId(),
				team == null ? null : team.getId(), monday, actorId, clock.instant());
		apply(task, request);
		groupTasks.save(task);
		notifyLeaders(task, actorId, "iskurGroupTaskAssigned");
		return build(program, monday);
	}

	/** A change to the task's text, kind, estimate, date or output; its target and week stay as they were. */
	@Transactional
	public IskurGroupTasksResponse edit(UUID actorId, UUID programId, UUID taskId, IskurGroupTaskRequest request) {
		Program program = workspace.requireEditable(actorId, programId);
		IskurGroupTask task = requireTask(program, taskId);
		requireOpenWeek(task.getWeekStart());
		String before = contentOf(task);
		if (request.scope() != task.getScope() || !request.weekStart().equals(task.getWeekStart())
				|| !request.targetId().equals(targetIdOf(task))) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurGroupTaskTargetFixed"));
		}
		apply(task, request);
		if (before.equals(contentOf(task))) {
			return build(program, task.getWeekStart());
		}
		task.setUpdatedAt(clock.instant());
		savedOrConflict(task);
		notifyLeaders(task, actorId, "iskurGroupTaskChanged");
		return build(program, task.getWeekStart());
	}

	/** The task goes; the person tasks made from it stay with their people, no longer linked. */
	@Transactional
	public IskurGroupTasksResponse delete(UUID actorId, UUID programId, UUID taskId) {
		Program program = workspace.requireEditable(actorId, programId);
		IskurGroupTask task = requireTask(program, taskId);
		LocalDate monday = requireOpenWeek(task.getWeekStart());
		notifyLeaders(task, actorId, "iskurGroupTaskCancelled");
		tasks.unlinkGroupTask(task.getId());
		completions.deleteAll(completions.findByGroupTaskIdIn(List.of(task.getId())));
		groupTasks.delete(task);
		groupTasks.flush();
		return build(program, monday);
	}

	/**
	 * "Geçen haftanın görevlerini kopyala": last week's tasks again in {@code weekStart}, their due dates a week later.
	 * A task the week already has (same target and title) is not copied twice, so a second click adds nothing. Each
	 * leader hears once, with how many tasks arrived for their team.
	 */
	@Transactional
	public IskurGroupTasksResponse copyPreviousWeek(UUID actorId, UUID programId, LocalDate weekStart) {
		Program program = workspace.requireEditable(actorId, programId);
		LocalDate monday = requireOpenWeek(weekStart);
		// Only what the week already has counts as copied: two same-titled tasks of last week both come along.
		Set<String> taken = groupTasks.findByProgramIdAndWeekStartOrderByCreatedAtAsc(program.getId(), monday)
				.stream()
				.map(IskurGroupTaskService::sameTaskKey)
				.collect(Collectors.toSet());
		List<IskurTeam> programTeams = teams.findByProgramIdOrderBySortOrderAscCreatedAtAsc(program.getId());
		Map<UUID, Integer> arrivedPerTeam = new LinkedHashMap<>();
		for (IskurGroupTask previous : groupTasks.findByProgramIdAndWeekStartOrderByCreatedAtAsc(program.getId(),
				monday.minusWeeks(1))) {
			if (taken.contains(sameTaskKey(previous))) {
				continue;
			}
			IskurGroupTask copy = new IskurGroupTask(program.getId(), previous.getScope(), previous.getUnitId(),
					previous.getTeamId(), monday, actorId, clock.instant());
			LocalDate due = previous.getDueDate();
			copy.setTitle(previous.getTitle());
			copy.setKind(previous.getKind());
			copy.setEstimatedMinutes(previous.getEstimatedMinutes());
			copy.setDueDate(due == null ? null : due.plusWeeks(1));
			copy.setNeedsOutput(previous.isNeedsOutput());
			copy.setDescription(previous.getDescription());
			groupTasks.save(copy);
			programTeams.stream()
					.filter(team -> reaches(copy, team))
					.forEach(team -> arrivedPerTeam.merge(team.getId(), 1, Integer::sum));
		}
		notifyCopied(arrivedPerTeam, actorId, monday);
		return build(program, monday);
	}

	// ---- The team's side ----

	/** Ekibim's card: the week's tasks for the caller's team and unit; {@code weekStart} null means this week. */
	@Transactional(readOnly = true)
	public IskurTeamGroupTasksResponse teamTasks(UUID actorId, @Nullable LocalDate weekStart) {
		IskurPlacement me = placementOf(actorId);
		return buildForTeam(me, weekStart == null ? mondayOf(today()) : requireMonday(weekStart));
	}

	/** A leader's "Tamamlandı" for their own team; marking it again only updates the output. */
	@Transactional
	public IskurTeamGroupTasksResponse markDone(UUID actorId, UUID taskId, IskurGroupTaskDoneRequest request) {
		IskurPlacement me = requireLeader(actorId);
		IskurGroupTask task = requireTeamTaskForUpdate(me, taskId);
		String outputLink = link(request.outputLink());
		String outputNote = TextUtils.normalizeOptional(request.outputNote());
		if (task.isNeedsOutput() && outputLink == null && outputNote == null) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurGroupTaskOutputRequired"));
		}
		IskurGroupTaskCompletion completion = completions.findByGroupTaskIdAndTeamId(task.getId(), me.getTeamId())
				.orElseGet(() -> new IskurGroupTaskCompletion(task.getId(), me.getTeamId()));
		completion.setCompletedBy(actorId);
		completion.setCompletedAt(clock.instant());
		completion.setOutputLink(outputLink);
		completion.setOutputNote(outputNote);
		completions.save(completion);
		return buildForTeam(me, task.getWeekStart());
	}

	/** A leader takes their team's "Tamamlandı" back. */
	@Transactional
	public IskurTeamGroupTasksResponse reopen(UUID actorId, UUID taskId) {
		IskurPlacement me = requireLeader(actorId);
		IskurGroupTask task = requireTeamTaskForUpdate(me, taskId);
		completions.findByGroupTaskIdAndTeamId(task.getId(), me.getTeamId()).ifPresent(completions::delete);
		return buildForTeam(me, task.getWeekStart());
	}

	// ---- Building the answers ----

	private IskurGroupTasksResponse build(Program program, LocalDate monday) {
		List<IskurGroupTask> week = groupTasks.findByProgramIdAndWeekStartOrderByCreatedAtAsc(program.getId(),
				monday);
		Map<UUID, IskurUnit> unitsById = units.findByProgramIdOrderBySortOrderAscCreatedAtAsc(program.getId())
				.stream()
				.collect(Collectors.toMap(IskurUnit::getId, Function.identity()));
		List<IskurTeam> programTeams = teams.findByProgramIdOrderBySortOrderAscCreatedAtAsc(program.getId());
		Map<UUID, List<IskurGroupTaskCompletion>> doneByTask = completionsOf(week);
		Map<UUID, List<IskurTask>> madeByTask = personTasksOf(week);
		Map<UUID, String> people = names(week, doneByTask);

		List<IskurGroupTasksResponse.Task> rows = new ArrayList<>();
		for (IskurGroupTask task : week) {
			List<IskurTeam> reached = programTeams.stream().filter(team -> reaches(task, team)).toList();
			Map<UUID, IskurGroupTaskCompletion> done = byTeam(doneByTask.getOrDefault(task.getId(), List.of()));
			Map<UUID, Long> made = madeByTask.getOrDefault(task.getId(), List.of()).stream()
					.collect(Collectors.groupingBy(IskurTask::getTeamId, Collectors.counting()));
			List<IskurGroupTasksResponse.TeamProgress> progress = reached.stream()
					.map(team -> progress(team, done.get(team.getId()), people,
							made.getOrDefault(team.getId(), 0L).intValue()))
					.toList();
			IskurUnit unit = unitsById.get(task.getUnitId());
			String teamName = reached.size() == 1 && task.getScope() == IskurGroupTaskScope.TEAM
					? reached.get(0).getName()
					: null;
			rows.add(new IskurGroupTasksResponse.Task(task.getId(), task.getScope(), task.getUnitId(),
					unit == null ? "" : unit.getName(), task.getTeamId(), teamName, task.getTitle(), task.getKind(),
					task.getEstimatedMinutes(), task.getDueDate(), task.isNeedsOutput(), task.getDescription(),
					nameOf(people, task.getCreatedBy()), progress));
		}
		boolean editable = program.getStatus() != ProgramStatus.COMPLETED && !monday.isBefore(mondayOf(today()));
		return new IskurGroupTasksResponse(monday, editable, rows);
	}

	private static IskurGroupTasksResponse.TeamProgress progress(IskurTeam team,
			@Nullable IskurGroupTaskCompletion completion, Map<UUID, String> people, int personTasks) {
		if (completion == null) {
			return new IskurGroupTasksResponse.TeamProgress(team.getId(), team.getName(), false, null, null, null,
					null, personTasks);
		}
		return new IskurGroupTasksResponse.TeamProgress(team.getId(), team.getName(), true,
				completion.getCompletedAt(), nameOf(people, completion.getCompletedBy()), completion.getOutputLink(),
				completion.getOutputNote(), personTasks);
	}

	private IskurTeamGroupTasksResponse buildForTeam(IskurPlacement me, LocalDate monday) {
		IskurTeam team = teams.findById(me.getTeamId())
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurTeamNotFound")));
		List<IskurGroupTask> week = groupTasks.findByUnitIdAndWeekStartOrderByCreatedAtAsc(team.getUnitId(), monday)
				.stream()
				.filter(task -> task.getScope() == IskurGroupTaskScope.UNIT || team.getId().equals(task.getTeamId()))
				.toList();
		Map<UUID, List<IskurGroupTaskCompletion>> doneByTask = completionsOf(week);
		Map<UUID, List<IskurTask>> madeByTask = personTasksOf(week);
		Map<UUID, String> people = names(week, doneByTask);
		List<IskurTeamGroupTasksResponse.Task> rows = new ArrayList<>();
		for (IskurGroupTask task : week) {
			IskurGroupTaskCompletion completion = byTeam(doneByTask.getOrDefault(task.getId(), List.of()))
					.get(team.getId());
			int made = (int) madeByTask.getOrDefault(task.getId(), List.of()).stream()
					.filter(personTask -> personTask.getTeamId().equals(team.getId()))
					.count();
			rows.add(teamRow(task, completion, people, made));
		}
		return new IskurTeamGroupTasksResponse(monday, me.getTeamRole() == IskurTeamRole.LEADER, rows);
	}

	private static IskurTeamGroupTasksResponse.Task teamRow(IskurGroupTask task,
			@Nullable IskurGroupTaskCompletion completion, Map<UUID, String> people, int personTasks) {
		if (completion == null) {
			return new IskurTeamGroupTasksResponse.Task(task.getId(), task.getScope(), task.getTitle(), task.getKind(),
					task.getEstimatedMinutes(), task.getDueDate(), task.isNeedsOutput(), task.getDescription(),
					nameOf(people, task.getCreatedBy()), false, null, null, null, null, personTasks);
		}
		return new IskurTeamGroupTasksResponse.Task(task.getId(), task.getScope(), task.getTitle(), task.getKind(),
				task.getEstimatedMinutes(), task.getDueDate(), task.isNeedsOutput(), task.getDescription(),
				nameOf(people, task.getCreatedBy()), true, completion.getCompletedAt(),
				nameOf(people, completion.getCompletedBy()), completion.getOutputLink(), completion.getOutputNote(),
				personTasks);
	}

	private Map<UUID, List<IskurGroupTaskCompletion>> completionsOf(List<IskurGroupTask> week) {
		if (week.isEmpty()) {
			return Map.of();
		}
		return completions.findByGroupTaskIdIn(ids(week)).stream()
				.collect(Collectors.groupingBy(IskurGroupTaskCompletion::getGroupTaskId));
	}

	private Map<UUID, List<IskurTask>> personTasksOf(List<IskurGroupTask> week) {
		if (week.isEmpty()) {
			return Map.of();
		}
		Map<UUID, List<IskurTask>> result = new HashMap<>();
		for (IskurTask personTask : tasks.findByGroupTaskIdIn(ids(week))) {
			UUID groupTaskId = personTask.getGroupTaskId();
			if (groupTaskId != null) {
				result.computeIfAbsent(groupTaskId, key -> new ArrayList<>()).add(personTask);
			}
		}
		return result;
	}

	private Map<UUID, String> names(List<IskurGroupTask> week, Map<UUID, List<IskurGroupTaskCompletion>> doneByTask) {
		Set<UUID> ids = new HashSet<>();
		week.stream().map(IskurGroupTask::getCreatedBy).filter(Objects::nonNull).forEach(ids::add);
		doneByTask.values().stream()
				.flatMap(List::stream)
				.map(IskurGroupTaskCompletion::getCompletedBy)
				.filter(Objects::nonNull)
				.forEach(ids::add);
		Map<UUID, String> result = new HashMap<>();
		if (!ids.isEmpty()) {
			users.findAllById(ids).forEach(user -> result.put(user.getId(), user.getFullName()));
		}
		return result;
	}

	private static @Nullable String nameOf(Map<UUID, String> people, @Nullable UUID id) {
		return id == null ? null : people.get(id);
	}

	private static Map<UUID, IskurGroupTaskCompletion> byTeam(List<IskurGroupTaskCompletion> done) {
		return done.stream()
				.collect(Collectors.toMap(IskurGroupTaskCompletion::getTeamId, Function.identity(),
						(first, second) -> first));
	}

	private static List<UUID> ids(Collection<IskurGroupTask> week) {
		return week.stream().map(IskurGroupTask::getId).toList();
	}

	// ---- Rules ----

	private record Target(IskurUnit unit, @Nullable IskurTeam team) {
	}

	private Target requireTarget(Program program, IskurGroupTaskScope scope, UUID targetId) {
		if (scope == IskurGroupTaskScope.UNIT) {
			IskurUnit unit = units.findById(targetId)
					.filter(found -> found.getProgramId().equals(program.getId()))
					.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurUnitNotFound")));
			return new Target(unit, null);
		}
		IskurTeam team = teams.findById(targetId)
				.filter(found -> found.getProgramId().equals(program.getId()))
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurTeamNotFound")));
		IskurUnit unit = units.findById(team.getUnitId())
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurUnitNotFound")));
		return new Target(unit, team);
	}

	private static UUID targetIdOf(IskurGroupTask task) {
		UUID teamId = task.getTeamId();
		return task.getScope() == IskurGroupTaskScope.TEAM && teamId != null ? teamId : task.getUnitId();
	}

	/** Locked: an edit or a removal waits for a leader's "Tamamlandı" on the same task, and the other way round. */
	private IskurGroupTask requireTask(Program program, UUID taskId) {
		return groupTasks.findForUpdate(taskId)
				.filter(task -> task.getProgramId().equals(program.getId()))
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurGroupTaskNotFound")));
	}

	/** A task for the leader's own team or unit, locked; any other is "not found", like another program's. */
	private IskurGroupTask requireTeamTaskForUpdate(IskurPlacement me, UUID taskId) {
		IskurTeam team = teams.findById(me.getTeamId())
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurTeamNotFound")));
		IskurGroupTask task = groupTasks.findForUpdate(taskId)
				.filter(found -> found.getProgramId().equals(me.getProgramId()))
				.filter(found -> found.getScope() == IskurGroupTaskScope.UNIT
						? found.getUnitId().equals(team.getUnitId())
						: team.getId().equals(found.getTeamId()))
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurGroupTaskNotFound")));
		requireLeaderWeek(task.getWeekStart(), today());
		programs.findById(me.getProgramId())
				.filter(program -> program.getStatus() == ProgramStatus.COMPLETED)
				.ifPresent(program -> {
					throw new InvalidRequestException(Texts.forRequest("error.iskurProgramArchived"));
				});
		return task;
	}

	private IskurPlacement placementOf(UUID actorId) {
		return interns.currentPlacement(actorId)
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurNotPlaced")));
	}

	private IskurPlacement requireLeader(UUID actorId) {
		IskurPlacement me = placementOf(actorId);
		if (me.getTeamRole() != IskurTeamRole.LEADER) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.iskurLeadersOnly"));
		}
		return me;
	}

	/** This week or a later one: a past week is a record of what was asked. */
	private LocalDate requireOpenWeek(LocalDate weekStart) {
		LocalDate monday = requireMonday(weekStart);
		LocalDate thisWeek = mondayOf(today());
		if (monday.isBefore(thisWeek)) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurGroupTaskPastWeek"));
		}
		if (monday.isAfter(thisWeek.plusWeeks(MAX_WEEKS_AHEAD))) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurGroupTaskTooFar", MAX_WEEKS_AHEAD));
		}
		return monday;
	}

	/**
	 * A leader works on this week's tasks, and on last week's until it is a week behind them: a task finished on Friday
	 * may be marked on Monday. Anything older is the record the coordinator reads. A week set ahead waits until it
	 * starts; leaders see it, but split it and mark it done only then.
	 */
	static void requireLeaderWeek(LocalDate weekStart, LocalDate today) {
		LocalDate thisWeek = mondayOf(today);
		if (weekStart.isBefore(thisWeek.minusWeeks(1))) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurGroupTaskPastWeek"));
		}
		if (weekStart.isAfter(thisWeek)) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurGroupTaskNotStarted"));
		}
	}

	private static void apply(IskurGroupTask task, IskurGroupTaskRequest request) {
		Integer estimate = request.estimatedMinutes();
		if (estimate != null && estimate % 30 != 0) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurTaskEstimateStep"));
		}
		LocalDate due = request.dueDate();
		if (due != null && (due.isBefore(task.getWeekStart()) || due.isAfter(task.getWeekStart().plusDays(6)))) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurGroupTaskDueInWeek"));
		}
		task.setTitle(request.title().strip());
		task.setKind(request.kind());
		task.setEstimatedMinutes(estimate);
		task.setDueDate(due);
		task.setNeedsOutput(request.needsOutput());
		task.setDescription(TextUtils.normalizeOptional(request.description()));
	}

	/** An edit that lost a race with another coordinator's change is a 409. */
	private void savedOrConflict(IskurGroupTask task) {
		try {
			groupTasks.saveAndFlush(task);
		} catch (ObjectOptimisticLockingFailureException concurrent) {
			throw new ConflictException(Texts.forRequest("error.iskurTaskConcurrent"));
		}
	}

	private static @Nullable String link(@Nullable String value) {
		String link = TextUtils.normalizeOptional(value);
		if (link != null && !HTTPS_LINK.matcher(link).matches()) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurTaskOutputLink"));
		}
		return link;
	}

	private static boolean reaches(IskurGroupTask task, IskurTeam team) {
		return task.getScope() == IskurGroupTaskScope.TEAM
				? team.getId().equals(task.getTeamId())
				: team.getUnitId().equals(task.getUnitId());
	}

	/** What leaders read of a task: an edit that leaves all of it as it was tells nobody. */
	private static String contentOf(IskurGroupTask task) {
		return String.join("|", task.getTitle(), task.getKind().name(), String.valueOf(task.getEstimatedMinutes()),
				String.valueOf(task.getDueDate()), String.valueOf(task.isNeedsOutput()),
				String.valueOf(task.getDescription()));
	}

	private static String sameTaskKey(IskurGroupTask task) {
		return task.getScope() + "|" + targetIdOf(task) + "|" + task.getTitle().strip().toLowerCase(Locale.ROOT);
	}

	// ---- Notifications ----

	private List<IskurTeam> teamsOf(IskurGroupTask task) {
		UUID teamId = task.getTeamId();
		if (task.getScope() == IskurGroupTaskScope.TEAM) {
			return teamId == null ? List.of() : teams.findById(teamId).stream().toList();
		}
		return teams.findByUnitId(task.getUnitId());
	}

	/** Leaders only: members hear when their leader gives them a person task, as with any task. */
	private void notifyLeaders(IskurGroupTask task, UUID coordinatorId, String key) {
		List<UUID> teamIds = teamsOf(task).stream().map(IskurTeam::getId).toList();
		Set<UUID> leaders = teamIds.isEmpty() ? Set.of()
				: placements.findByTeamIdIn(teamIds).stream()
						.filter(placement -> placement.getTeamRole() == IskurTeamRole.LEADER)
						.map(IskurPlacement::getUserId)
						.collect(Collectors.toCollection(LinkedHashSet::new));
		if (leaders.isEmpty()) {
			return;
		}
		String coordinatorName = users.findById(coordinatorId).map(AppUser::getFullName).orElse("");
		String week = DAY_FORMAT.format(task.getWeekStart());
		users.findAllById(leaders)
				.forEach(reader -> notifications.create(reader, NotificationCategory.TASK_ASSIGNED,
						Texts.get(reader, "notification." + key + ".title"),
						Texts.get(reader, "notification." + key + ".body", coordinatorName,
								TextUtils.clip(task.getTitle(), NOTIFIED_TITLE_MAX), week),
						TEAM_HREF));
	}

	private void notifyCopied(Map<UUID, Integer> arrivedPerTeam, UUID coordinatorId, LocalDate monday) {
		if (arrivedPerTeam.isEmpty()) {
			return;
		}
		Map<UUID, Integer> perLeader = new HashMap<>();
		for (IskurPlacement placement : placements.findByTeamIdIn(arrivedPerTeam.keySet())) {
			if (placement.getTeamRole() == IskurTeamRole.LEADER) {
				perLeader.merge(placement.getUserId(), arrivedPerTeam.getOrDefault(placement.getTeamId(), 0),
						Integer::sum);
			}
		}
		if (perLeader.isEmpty()) {
			return;
		}
		String coordinatorName = users.findById(coordinatorId).map(AppUser::getFullName).orElse("");
		String week = DAY_FORMAT.format(monday);
		users.findAllById(perLeader.keySet())
				.forEach(reader -> notifications.create(reader, NotificationCategory.TASK_ASSIGNED,
						Texts.get(reader, "notification.iskurGroupTasksCopied.title"),
						Texts.get(reader, "notification.iskurGroupTasksCopied.body", coordinatorName,
								perLeader.getOrDefault(reader.getId(), 0), week),
						TEAM_HREF));
	}

	// ---- Time ----

	private LocalDate today() {
		return LocalDate.now(clock.withZone(MeetingSlotTimes.APP_ZONE));
	}

	static LocalDate mondayOf(LocalDate date) {
		return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
	}

	private static LocalDate requireMonday(LocalDate weekStart) {
		if (weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurWeekNotMonday"));
		}
		return weekStart;
	}
}
