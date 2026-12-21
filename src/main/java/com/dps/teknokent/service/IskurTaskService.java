package com.dps.teknokent.service;

import java.text.Collator;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.IskurGroupTaskScope;
import com.dps.teknokent.domain.IskurTaskKind;
import com.dps.teknokent.domain.IskurTaskStatus;
import com.dps.teknokent.domain.IskurTeamRole;
import com.dps.teknokent.domain.IskurWeeklySplit;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.dto.requests.IskurTaskRequest;
import com.dps.teknokent.dto.requests.IskurTaskUpdateRequest;
import com.dps.teknokent.dto.responses.IskurTaskResponse;
import com.dps.teknokent.dto.responses.IskurTeamTasksResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurGroupTask;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurTask;
import com.dps.teknokent.entity.IskurTeam;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurGroupTaskRepository;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurTaskRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
import com.dps.teknokent.repository.IskurUnitRepository;
import com.dps.teknokent.repository.IskurWorkEntryRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

/**
 * Team tasks (Figma 2.1 "Ekibim / görev atama" and the proposed "Görev detayı"): a leader assigns work to their own
 * sub-group or to themselves, the assignee records the actual time and the output, then completes the task or hands it
 * over to next week. A leader sees the whole team's tasks; a member sees only their own. The output may come with
 * files, which the assignee hands in and the team's leaders read.
 */
@Service
public class IskurTaskService {

	/** A task is due within the next eight weeks: the trial weeks plus a margin. */
	static final int MAX_DAYS_AHEAD = 56;
	private static final Pattern HTTPS_LINK = Pattern.compile("^https://\\S+$");
	private static final DateTimeFormatter DUE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
	private static final Locale TR = Locale.forLanguageTag("tr");

	private final IskurInternService interns;
	private final IskurPlacementRepository placements;
	private final IskurTeamRepository teams;
	private final IskurUnitRepository units;
	private final IskurTaskRepository tasks;
	private final IskurWorkEntryRepository workEntries;
	private final AppUserRepository users;
	private final ProgramRepository programs;
	private final NotificationService notifications;
	private final IskurOnboardingService onboarding;
	private final IskurTaskOutputFiles outputFiles;
	private final IskurGroupTaskRepository groupTasks;
	private final Clock clock;

	@Autowired
	public IskurTaskService(IskurInternService interns, IskurPlacementRepository placements,
			IskurTeamRepository teams, IskurUnitRepository units, IskurTaskRepository tasks,
			IskurWorkEntryRepository workEntries, AppUserRepository users, ProgramRepository programs,
			NotificationService notifications, IskurOnboardingService onboarding, IskurTaskOutputFiles outputFiles,
			IskurGroupTaskRepository groupTasks) {
		this(interns, placements, teams, units, tasks, workEntries, users, programs, notifications, onboarding,
				outputFiles, groupTasks, Clock.systemUTC());
	}

	IskurTaskService(IskurInternService interns, IskurPlacementRepository placements, IskurTeamRepository teams,
			IskurUnitRepository units, IskurTaskRepository tasks, IskurWorkEntryRepository workEntries,
			AppUserRepository users, ProgramRepository programs,
			NotificationService notifications, IskurOnboardingService onboarding, IskurTaskOutputFiles outputFiles,
			IskurGroupTaskRepository groupTasks, Clock clock) {
		this.interns = interns;
		this.placements = placements;
		this.teams = teams;
		this.units = units;
		this.tasks = tasks;
		this.workEntries = workEntries;
		this.users = users;
		this.programs = programs;
		this.notifications = notifications;
		this.onboarding = onboarding;
		this.outputFiles = outputFiles;
		this.groupTasks = groupTasks;
		this.clock = clock;
	}

	/** The caller's team and the week's tasks; {@code weekStart} null means this week. */
	@Transactional(readOnly = true)
	public IskurTeamTasksResponse teamTasks(UUID actorId, @Nullable LocalDate weekStart) {
		IskurPlacement me = placementOf(actorId);
		return build(me, weekStart == null ? mondayOf(today()) : requireMonday(weekStart));
	}

	/** "Görevi ata": only a leader, only to themselves or a member of their team; the assignee is notified. */
	@Transactional
	public IskurTeamTasksResponse create(UUID actorId, IskurTaskRequest request) {
		IskurPlacement me = placementOf(actorId);
		if (me.getTeamRole() != IskurTeamRole.LEADER) {
			throw forbidden("error.iskurLeadersOnly");
		}
		requireOpenProgram(me.getProgramId());
		IskurPlacement assignee = requireAssignable(me, request.assigneeId());
		requireEstimateStep(request);
		requireDueDate(request.dueDate());
		requireWorkDay(me.getProgramId(), assignee.getUserId(), request.dueDate());
		IskurTask task = new IskurTask(me.getProgramId(), me.getTeamId(), assignee.getUserId(), actorId,
				clock.instant());
		task.setGroupTaskId(requireOwnGroupTask(me, request.groupTaskId()));
		requireOnlyContributionProject(me.getProgramId(), assignee.getUserId(), request.kind(), task);
		apply(task, request);
		tasks.save(task);
		if (!assignee.getUserId().equals(actorId)) {
			notifyAssigned(task, actorId);
		}
		return build(me, mondayOf(task.getDueDate()));
	}

	/**
	 * "Düzenle" and "Başka üyeye ata": a leader of the team changes the task, or gives it to someone they may assign
	 * to.
	 * A done task is locked until it is reopened. A due date that does not change is not checked again, so its
	 * assignee's late task can still be edited; someone new gets a date ahead. A task that goes to someone else starts
	 * afresh: what its first assignee logged stays in
	 * their own work log, and files they handed in keep it with them.
	 */
	@Transactional
	public IskurTeamTasksResponse edit(UUID actorId, UUID taskId, IskurTaskRequest request) {
		IskurTask task = requireTaskForUpdate(taskId);
		Access access = accessOf(actorId, task);
		if (!access.manages()) {
			throw forbidden("error.iskurLeadersOnly");
		}
		requireOpenProgram(task.getProgramId());
		if (task.getStatus() == IskurTaskStatus.DONE) {
			throw new ConflictException(Texts.forRequest("error.iskurTaskDoneLocked"));
		}
		UUID before = task.getAssigneeId();
		boolean reassigned = !before.equals(request.assigneeId());
		boolean dueMoved = !task.getDueDate().equals(request.dueDate());
		if (reassigned) {
			requireAssignable(access.placement(), request.assigneeId());
			if (outputFiles.count(task.getId()) > 0) {
				throw new ConflictException(Texts.forRequest("error.iskurTaskHasFiles"));
			}
		}
		requireEstimateStep(request);
		if (dueMoved || reassigned) {
			requireDueDate(request.dueDate());
			requireWorkDay(task.getProgramId(), request.assigneeId(), request.dueDate());
		}
		if (reassigned || task.getStatus() == IskurTaskStatus.OPEN) {
			requireOnlyContributionProject(task.getProgramId(), request.assigneeId(), request.kind(), task);
		}

		Instant now = clock.instant();
		if (reassigned) {
			workEntries.detachTask(task.getId());
			task.reassign(request.assigneeId(), now);
		}
		apply(task, request);
		task.setUpdatedAt(now);
		savedOrConflict(() -> tasks.saveAndFlush(task));
		if (reassigned) {
			notifyTask(before, actorId, "iskurTaskTaken", task.getTitle(), "/student/team");
			notifyIfOther(task, actorId, () -> notifyAssigned(task, actorId));
		} else {
			notifyIfOther(task, actorId, () -> notifyTask(task.getAssigneeId(), actorId, "iskurTaskChanged",
					task.getTitle(), taskHref(task)));
		}
		return build(access.placement(), mondayOf(task.getDueDate()));
	}

	private static void apply(IskurTask task, IskurTaskRequest request) {
		task.setTitle(request.title().strip());
		task.setKind(request.kind());
		task.setEstimatedMinutes(request.estimatedMinutes());
		task.setDueDate(request.dueDate());
		task.setNeedsOutput(request.needsOutput());
		task.setDescription(TextUtils.normalizeOptional(request.description()));
	}

	/** The leader themselves, or any member of their team (21 Dec: both leaders assign), never a fellow leader. */
	private IskurPlacement requireAssignable(IskurPlacement leader, UUID assigneeId) {
		return placements.findByProgramIdAndUserId(leader.getProgramId(), assigneeId)
				.filter(placement -> placement.getTeamId().equals(leader.getTeamId()))
				.filter(placement -> assignableBy(leader, placement))
				.orElseThrow(() -> new InvalidRequestException(
						Texts.forRequest("error.iskurTaskAssigneeNotInSubgroup")));
	}

	private static boolean assignableBy(IskurPlacement leader, IskurPlacement placement) {
		return placement.getUserId().equals(leader.getUserId()) || placement.getTeamRole() == IskurTeamRole.MEMBER;
	}

	private static void requireEstimateStep(IskurTaskRequest request) {
		if (request.estimatedMinutes() % IskurWeeklySplit.STEP_MINUTES != 0) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurTaskEstimateStep"));
		}
	}

	private void requireDueDate(LocalDate dueDate) {
		LocalDate today = today();
		if (dueDate.isBefore(today) || dueDate.isAfter(today.plusDays(MAX_DAYS_AHEAD))) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurTaskDueDate", MAX_DAYS_AHEAD));
		}
	}

	/** Due on one of the assignee's work days, once they have given them (onboarding); before that, any day. */
	private void requireWorkDay(UUID programId, UUID assigneeId, LocalDate dueDate) {
		Set<DayOfWeek> workDays = onboarding.workDays(programId, assigneeId);
		if (!workDays.isEmpty() && !workDays.contains(dueDate.getDayOfWeek())) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurTaskNotWorkDay"));
		}
	}

	/** "Öğrenci başına tek katkı projesi": one open at a time; a done or handed-over one does not count. */
	private void requireOnlyContributionProject(UUID programId, UUID assigneeId, IskurTaskKind kind,
			IskurTask task) {
		if (kind != IskurTaskKind.CONTRIBUTION_PROJECT) {
			return;
		}
		// Two leaders at once must not each open one.
		placements.findForUpdate(programId, assigneeId);
		tasks.findByProgramIdAndAssigneeIdAndKindAndStatus(programId, assigneeId, kind, IskurTaskStatus.OPEN).stream()
				.filter(other -> !other.getId().equals(task.getId()))
				.findFirst()
				.ifPresent(other -> {
					// A task of another team is not named to this one's leader.
					throw new InvalidRequestException(other.getTeamId().equals(task.getTeamId())
							? Texts.forRequest("error.iskurTaskContributionProject", other.getTitle())
							: Texts.forRequest("error.iskurTaskContributionProjectElsewhere"));
				});
	}

	@Transactional(readOnly = true)
	public IskurTaskResponse task(UUID actorId, UUID taskId) {
		IskurTask task = requireTask(taskId);
		return response(task, accessOf(actorId, task));
	}

	/**
	 * The assignee's time and output are replaced as sent; {@code status} then completes the task (time required, and
	 * an output when the task asks for one), hands it over (reason required) or reopens it. A done task is locked until
	 * it is reopened, by its assignee (a completion by mistake) or a leader of the team; a leader may only reopen.
	 */
	@Transactional
	public IskurTaskResponse update(UUID actorId, UUID taskId, IskurTaskUpdateRequest request) {
		IskurTask task = requireTask(taskId);
		Access access = accessOf(actorId, task);
		requireOpenProgram(task.getProgramId());
		IskurTaskStatus target = request.status();
		if (!access.works() && target != IskurTaskStatus.OPEN) {
			throw forbidden("error.iskurTaskAssigneeOnly");
		}
		if (task.getStatus() == IskurTaskStatus.DONE && target != IskurTaskStatus.OPEN) {
			throw new ConflictException(Texts.forRequest("error.iskurTaskDoneLocked"));
		}
		Instant now = clock.instant();
		if (target == IskurTaskStatus.OPEN) {
			if (task.getStatus() != IskurTaskStatus.OPEN) {
				task.reopen(now);
			}
		} else if (access.works()) {
			task.setActualMinutes(request.actualMinutes());
			task.setOutputLink(link(request.outputLink()));
			task.setOutputNote(TextUtils.normalizeOptional(request.outputNote()));
			task.setUpdatedAt(now);
			if (target == IskurTaskStatus.DONE) {
				requireCompletable(task);
				task.complete(now);
			} else if (target == IskurTaskStatus.HANDED_OVER) {
				String reason = TextUtils.normalizeOptional(request.handoverReason());
				if (reason == null) {
					throw new InvalidRequestException(Texts.forRequest("error.iskurTaskHandoverReason"));
				}
				task.handOver(reason, now);
			}
		}
		return response(savedOrConflict(() -> tasks.saveAndFlush(task)), access);
	}

	private void requireCompletable(IskurTask task) {
		if (task.getActualMinutes() == null) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurTaskActualRequired"));
		}
		if (task.isNeedsOutput() && task.getOutputLink() == null && task.getOutputNote() == null
				&& outputFiles.count(task.getId()) == 0) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurTaskOutputRequired"));
		}
	}

	/**
	 * The assignee hands in a file with their task, up to {@link IskurTaskOutputFiles#MAX_FILES_PER_TASK}. A done task
	 * takes none until it is reopened. The task row is locked while its files are counted and changed, so two uploads
	 * at once cannot both slip under the limit; the version bump still makes an upload racing a completion a 409.
	 */
	@Transactional
	public IskurTaskResponse attachOutput(UUID actorId, UUID taskId, @Nullable MultipartFile file) {
		IskurTask task = requireTaskForUpdate(taskId);
		Access access = requireWorkable(actorId, task);
		Instant now = clock.instant();
		outputFiles.add(task.getId(), actorId, file, now);
		task.setUpdatedAt(now);
		return response(savedOrConflict(() -> tasks.saveAndFlush(task)), access);
	}

	/** The uploader takes their own file back, while the task is not done. */
	@Transactional
	public IskurTaskResponse removeOutput(UUID actorId, UUID taskId, UUID outputId) {
		IskurTask task = requireTaskForUpdate(taskId);
		Access access = requireWorkable(actorId, task);
		// With no bucket the stored object could not go, and would stay behind without its row.
		outputFiles.requireEnabled();
		IskurTaskOutputFiles.Entry entry = outputFiles.require(task.getId(), outputId);
		if (!entry.output().getUploadedBy().equals(actorId)) {
			throw forbidden("error.iskurTaskOutputUploaderOnly");
		}
		outputFiles.remove(entry);
		task.setUpdatedAt(clock.instant());
		return response(savedOrConflict(() -> tasks.saveAndFlush(task)), access);
	}

	/** A handed-in file, for the task's assignee and the leaders of its team; checked on every download. */
	@Transactional(readOnly = true)
	public IskurApplicationService.DocumentContent output(UUID actorId, UUID taskId, UUID outputId) {
		IskurTask task = requireTask(taskId);
		accessOf(actorId, task);
		return outputFiles.content(outputFiles.require(task.getId(), outputId));
	}

	/** The assignee, on a task that still takes changes: the program is open and the task is not done. */
	private Access requireWorkable(UUID actorId, IskurTask task) {
		Access access = accessOf(actorId, task);
		if (!access.works()) {
			throw forbidden("error.iskurTaskAssigneeOnly");
		}
		requireOpenProgram(task.getProgramId());
		if (task.getStatus() == IskurTaskStatus.DONE) {
			throw new ConflictException(Texts.forRequest("error.iskurTaskDoneLocked"));
		}
		return access;
	}

	/**
	 * "İptal et": a leader of the team takes a task back and its assignee is told; the log lines that used it keep
	 * their own title and minutes.
	 */
	@Transactional
	public IskurTeamTasksResponse delete(UUID actorId, UUID taskId) {
		IskurTask task = requireTask(taskId);
		Access access = accessOf(actorId, task);
		if (!access.manages()) {
			throw forbidden("error.iskurLeadersOnly");
		}
		requireOpenProgram(task.getProgramId());
		outputFiles.removeAll(task.getId());
		savedOrConflict(() -> {
			tasks.delete(task);
			tasks.flush();
			return task;
		});
		notifyIfOther(task, actorId, () -> notifyTask(task.getAssigneeId(), actorId, "iskurTaskCancelled",
				task.getTitle(), "/student/team"));
		return build(access.placement(), mondayOf(task.getDueDate()));
	}

	private IskurTeamTasksResponse build(IskurPlacement me, LocalDate monday) {
		IskurTeam team = teams.findById(me.getTeamId())
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurTeamNotFound")));
		String unitName = units.findById(team.getUnitId()).map(unit -> unit.getName()).orElse("");
		List<IskurPlacement> teammates = placements.findByTeamId(team.getId());
		boolean leader = me.getTeamRole() == IskurTeamRole.LEADER;
		LocalDate sunday = monday.plusDays(6);
		List<IskurTask> weekTasks = leader
				? tasks.findByTeamIdAndDueDateBetweenOrderByDueDateAscCreatedAtAsc(team.getId(), monday, sunday)
				: tasks.findByAssigneeIdAndTeamIdAndDueDateBetweenOrderByDueDateAscCreatedAtAsc(me.getUserId(),
						team.getId(), monday, sunday);

		Set<UUID> ids = new HashSet<>();
		teammates.forEach(placement -> ids.add(placement.getUserId()));
		weekTasks.forEach(task -> ids.add(task.getAssigneeId()));
		weekTasks.stream().map(IskurTask::getCreatedBy).filter(Objects::nonNull).forEach(ids::add);
		Map<UUID, String> people = names(ids, null);

		Collator collator = Collator.getInstance(TR);
		Comparator<IskurPlacement> byName = Comparator
				.comparing(placement -> people.getOrDefault(placement.getUserId(), ""), collator);
		List<IskurPlacement> ordered = ordered(me, teammates, byName);
		Map<UUID, List<IskurTask>> byAssignee = weekTasks.stream()
				.collect(Collectors.groupingBy(IskurTask::getAssigneeId));
		Map<UUID, List<IskurTaskOutputFiles.Entry>> files = outputFiles
				.byTask(weekTasks.stream().map(IskurTask::getId).toList());
		boolean filesEnabled = outputFiles.enabled();
		List<IskurPlacement> shown = leader ? ordered : List.of(me);

		List<IskurTeamTasksResponse.Member> members = shown.stream()
				.map(placement -> member(placement, me, leader, people, team.getName(),
						byAssignee.getOrDefault(placement.getUserId(), List.of()), files, filesEnabled))
				.toList();
		List<IskurTeamTasksResponse.RosterPerson> roster = ordered.stream()
				.map(placement -> new IskurTeamTasksResponse.RosterPerson(placement.getUserId(),
						people.getOrDefault(placement.getUserId(), ""), placement.getTeamRole(),
						placement.getLeaderId()))
				.toList();
		return new IskurTeamTasksResponse(monday, new IskurTeamTasksResponse.Team(team.getId(), team.getName(),
				unitName), me.getTeamRole(), leader, members, roster);
	}

	/**
	 * The caller first, then their own sub-group, then the other leader and their sub-group, then members without a
	 * leader; names in Turkish order within each group.
	 */
	private static List<IskurPlacement> ordered(IskurPlacement me, List<IskurPlacement> teammates,
			Comparator<IskurPlacement> byName) {
		Set<IskurPlacement> result = new LinkedHashSet<>();
		result.add(me);
		UUID myLeader = me.getTeamRole() == IskurTeamRole.LEADER ? me.getUserId() : me.getLeaderId();
		List<IskurPlacement> leaders = teammates.stream()
				.filter(placement -> placement.getTeamRole() == IskurTeamRole.LEADER)
				.sorted(Comparator.comparing((IskurPlacement placement) -> !placement.getUserId().equals(myLeader))
						.thenComparing(byName))
				.toList();
		for (IskurPlacement leaderPlacement : leaders) {
			result.add(leaderPlacement);
			teammates.stream()
					.filter(placement -> leaderPlacement.getUserId().equals(placement.getLeaderId()))
					.sorted(byName)
					.forEach(result::add);
		}
		teammates.stream().sorted(byName).forEach(result::add);
		return new ArrayList<>(result);
	}

	private IskurTeamTasksResponse.Member member(IskurPlacement placement, IskurPlacement me, boolean leader,
			Map<UUID, String> people, String teamName, List<IskurTask> own,
			Map<UUID, List<IskurTaskOutputFiles.Entry>> files, boolean filesEnabled) {
		Integer days = placement.getWeeklyDays() == null ? null : placement.getWeeklyDays().intValue();
		Integer target = days == null ? null : IskurWeeklySplit.of(days, placement.getMentoringMinutes()).teamMinutes();
		int planned = own.stream()
				.filter(task -> task.getStatus() != IskurTaskStatus.HANDED_OVER)
				.mapToInt(IskurTask::getEstimatedMinutes)
				.sum();
		boolean assignable = leader && assignableBy(me, placement);
		List<IskurTaskResponse> rows = own.stream()
				.map(task -> response(task, new Access(me, task.getAssigneeId().equals(me.getUserId()), leader),
						teamName, people, files.getOrDefault(task.getId(), List.of()), filesEnabled))
				.toList();
		List<DayOfWeek> workDays = onboarding.workDays(placement.getProgramId(), placement.getUserId()).stream()
				.sorted()
				.toList();
		return new IskurTeamTasksResponse.Member(placement.getUserId(),
				people.getOrDefault(placement.getUserId(), ""), placement.getTeamRole(), days, target, planned,
				target != null && planned > target, assignable, workDays, rows);
	}

	/** One task with its team, people and files looked up; the list builds its rows from what it loaded once. */
	private IskurTaskResponse response(IskurTask task, Access access) {
		return response(task, access, teamName(task.getTeamId()),
				names(Set.of(task.getAssigneeId()), task.getCreatedBy()), outputFiles.ofTask(task.getId()),
				outputFiles.enabled());
	}

	private static IskurTaskResponse response(IskurTask task, Access access, String teamName,
			Map<UUID, String> people, List<IskurTaskOutputFiles.Entry> files, boolean filesEnabled) {
		UUID by = task.getCreatedBy();
		UUID viewer = access.placement().getUserId();
		boolean open = task.getStatus() != IskurTaskStatus.DONE;
		List<IskurTaskResponse.OutputFile> handedIn = files.stream()
				.map(entry -> new IskurTaskResponse.OutputFile(entry.output().getId(),
						entry.file().getOriginalFilename(), entry.file().getContentType(),
						entry.file().getSizeBytes(), entry.output().getCreatedAt(),
						access.works() && open && entry.output().getUploadedBy().equals(viewer)))
				.toList();
		boolean canAttach = access.works() && open && filesEnabled
				&& handedIn.size() < IskurTaskOutputFiles.MAX_FILES_PER_TASK;
		return new IskurTaskResponse(task.getId(), task.getTeamId(), teamName,
				new IskurTaskResponse.Person(task.getAssigneeId(), people.getOrDefault(task.getAssigneeId(), "")),
				by == null ? null : new IskurTaskResponse.Person(by, people.getOrDefault(by, "")),
				task.getTitle(), task.getKind(), task.getEstimatedMinutes(), task.getDueDate(), task.isNeedsOutput(),
				task.getDescription(), task.getStatus(), task.getActualMinutes(), task.getOutputLink(),
				task.getOutputNote(), task.getHandoverReason(), task.getCompletedAt(), task.getCreatedAt(),
				access.works(), access.manages(), handedIn, filesEnabled, canAttach);
	}

	/** Who may open the task: its assignee, or a leader of its team. Anyone else is told it does not exist. */
	private Access accessOf(UUID actorId, IskurTask task) {
		IskurPlacement mine = placements.findByProgramIdAndUserId(task.getProgramId(), actorId)
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurTaskNotFound")));
		// Both need the caller to be on the task's team now: someone moved to another team hands their old tasks to
		// that team's leaders.
		boolean onTeam = mine.getTeamId().equals(task.getTeamId());
		boolean works = onTeam && task.getAssigneeId().equals(actorId);
		boolean manages = onTeam && mine.getTeamRole() == IskurTeamRole.LEADER;
		if (!works && !manages) {
			throw new ResourceNotFoundException(Texts.forRequest("error.iskurTaskNotFound"));
		}
		return new Access(mine, works, manages);
	}

	private IskurTask requireTaskForUpdate(UUID taskId) {
		return tasks.findForUpdate(taskId)
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurTaskNotFound")));
	}

	private IskurTask requireTask(UUID taskId) {
		return tasks.findById(taskId)
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurTaskNotFound")));
	}

	private IskurPlacement placementOf(UUID actorId) {
		return interns.currentPlacement(actorId)
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurNotPlaced")));
	}

	/** "Göreve dönüştür": a person task may come from a coordinator's task for the leader's own team or unit. */
	private @Nullable UUID requireOwnGroupTask(IskurPlacement me, @Nullable UUID groupTaskId) {
		if (groupTaskId == null) {
			return null;
		}
		UUID unitId = teams.findById(me.getTeamId()).map(IskurTeam::getUnitId).orElse(null);
		// Locked, so a coordinator removing it waits and the link never points at a task that is gone.
		IskurGroupTask groupTask = groupTasks.findForUpdate(groupTaskId)
				.filter(found -> found.getProgramId().equals(me.getProgramId()))
				.filter(found -> found.getScope() == IskurGroupTaskScope.TEAM
						? me.getTeamId().equals(found.getTeamId())
						: found.getUnitId().equals(unitId))
				.orElseThrow(() -> new InvalidRequestException(Texts.forRequest("error.iskurGroupTaskNotFound")));
		IskurGroupTaskService.requireLeaderWeek(groupTask.getWeekStart(), today());
		return groupTask.getId();
	}

	private void requireOpenProgram(UUID programId) {
		programs.findById(programId)
				.filter(program -> program.getStatus() == ProgramStatus.COMPLETED)
				.ifPresent(program -> {
					throw new InvalidRequestException(Texts.forRequest("error.iskurProgramArchived"));
				});
	}

	private static void notifyIfOther(IskurTask task, UUID actorId, Runnable notify) {
		if (!task.getAssigneeId().equals(actorId)) {
			notify.run();
		}
	}

	/** Tells someone what a leader did with a task; a leader who did it to their own task is told nothing. */
	private void notifyTask(UUID recipientId, UUID leaderId, String key, String title, String href) {
		if (recipientId.equals(leaderId)) {
			return;
		}
		users.findById(recipientId).ifPresent(reader -> notifications.create(reader,
				NotificationCategory.TASK_ASSIGNED, Texts.get(reader, "notification." + key + ".title"),
				Texts.get(reader, "notification." + key + ".body",
						users.findById(leaderId).map(AppUser::getFullName).orElse(""), title),
				href));
	}

	private static String taskHref(IskurTask task) {
		return "/student/team/tasks/" + task.getId();
	}

	private void notifyAssigned(IskurTask task, UUID leaderId) {
		Optional<AppUser> recipient = users.findById(task.getAssigneeId());
		if (recipient.isEmpty()) {
			return;
		}
		String leaderName = users.findById(leaderId).map(AppUser::getFullName).orElse("");
		AppUser reader = recipient.get();
		notifications.create(reader, NotificationCategory.TASK_ASSIGNED,
				Texts.get(reader, "notification.iskurTaskAssigned.title"),
				Texts.get(reader, "notification.iskurTaskAssigned.body", leaderName, task.getTitle(),
						DUE_FORMAT.format(task.getDueDate())),
				taskHref(task));
	}

	private Map<UUID, String> names(Set<UUID> ids, @Nullable UUID also) {
		Set<UUID> wanted = new HashSet<>(ids);
		if (also != null) {
			wanted.add(also);
		}
		Map<UUID, String> result = new HashMap<>();
		users.findAllById(wanted).forEach(user -> result.put(user.getId(), user.getFullName()));
		return result;
	}

	private String teamName(UUID teamId) {
		return teams.findById(teamId).map(IskurTeam::getName).orElse("");
	}

	private static @Nullable String link(@Nullable String value) {
		String link = TextUtils.normalizeOptional(value);
		if (link != null && !HTTPS_LINK.matcher(link).matches()) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurTaskOutputLink"));
		}
		return link;
	}

	/** A change that lost a race with another one (two tabs, a leader deleting while the assignee saves) is a 409. */
	private static IskurTask savedOrConflict(Supplier<IskurTask> write) {
		try {
			return write.get();
		} catch (ObjectOptimisticLockingFailureException concurrent) {
			throw new ConflictException(Texts.forRequest("error.iskurTaskConcurrent"));
		}
	}

	private LocalDate today() {
		return LocalDate.now(clock.withZone(MeetingSlotTimes.APP_ZONE));
	}

	static LocalDate mondayOf(LocalDate date) {
		return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
	}

	static LocalDate requireMonday(LocalDate weekStart) {
		if (weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurWeekNotMonday"));
		}
		return weekStart;
	}

	private static ResponseStatusException forbidden(String key) {
		return new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest(key));
	}

	/** The caller's placement, whether they are the task's assignee, and whether they lead its team. */
	private record Access(IskurPlacement placement, boolean works, boolean manages) {
	}
}
