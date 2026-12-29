package com.dps.teknokent.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.ActionItemStatus;
import com.dps.teknokent.domain.BottleneckStatus;
import com.dps.teknokent.domain.CoordinatorAgendaKind;
import com.dps.teknokent.domain.DocumentKind;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.ProgramBlocker;
import com.dps.teknokent.domain.ProgramEventKind;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramKind;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.TeamChangeStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateProgramEventRequest;
import com.dps.teknokent.dto.requests.ReplaceProgramPhasesRequest;
import com.dps.teknokent.dto.requests.UpdateProgramDetailsRequest;
import com.dps.teknokent.dto.responses.CoordinatorOverviewResponse;
import com.dps.teknokent.dto.responses.CoordinatorProgramResponse;
import com.dps.teknokent.dto.responses.ProgramCountsResponse;
import com.dps.teknokent.dto.responses.ProgramEventResponse;
import com.dps.teknokent.dto.responses.ProgramPhaseResponse;
import com.dps.teknokent.entity.ActionItem;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Bottleneck;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramEvent;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramPhase;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ProgramWorkOpenException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.ActionItemRepository;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.BottleneckRepository;
import com.dps.teknokent.repository.MeetingNoteRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorCount;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramEventRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramPhaseRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.repository.StoredDocumentRepository;
import com.dps.teknokent.repository.TeamChangeRequestRepository;
import com.dps.teknokent.security.AdminAccess;
import com.dps.teknokent.util.EmailDomains;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.ProgramActivity;
import com.dps.teknokent.util.ProgramCalendar;
import com.dps.teknokent.util.ProgramCoordination;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The coordinator's view of their programs: list cards, the overview tab, and the program's schedule
 * (details, phases, events). An admin sees and edits every program; a coordinator only their own.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class CoordinatorProgramService {

	// Same definitions as the admin overview: PLANNED or ACTIVE means the team has a mentor.
	private static final Set<MentorshipStatus> MATCHED = EnumSet.of(MentorshipStatus.ACTIVE, MentorshipStatus.PLANNED);
	private static final List<BottleneckStatus> OPEN_BOTTLENECKS = List.of(BottleneckStatus.OPEN,
			BottleneckStatus.IN_PROGRESS);
	private static final List<ActionItemStatus> CLOSED_ACTIONS = List.of(ActionItemStatus.COMPLETED,
			ActionItemStatus.CANCELLED);
	public static final String SEMESTER_OF_KIND_RUNNING = "SEMESTER_OF_KIND_RUNNING";
	private static final int RISKY_TOPIC_LIMIT = 3;
	private static final int AWAITING_TEAM_LIMIT = 5;
	private static final int UPCOMING_EVENT_LIMIT = 6;
	private static final int AGENDA_DAYS = 7;
	private static final int AGENDA_LIMIT = 20;
	private static final int SLOW_REPLY_DAYS = 3;
	private static final int MISSING_NOTE_DAYS = 14;

	private final DomainLookupService domainLookupService;
	private final AppUserRepository appUserRepository;
	private final ProgramRepository programRepository;
	private final ProgramCoordinatorRepository programCoordinatorRepository;
	private final ProgramPhaseRepository programPhaseRepository;
	private final StoredDocumentRepository storedDocumentRepository;
	private final ProgramEventRepository programEventRepository;
	private final ProgramStartupRepository programStartupRepository;
	private final ProgramMentorRepository programMentorRepository;
	private final OrganizationRepository organizationRepository;
	private final MentorshipRepository mentorshipRepository;
	private final MeetingRepository meetingRepository;
	private final BottleneckRepository bottleneckRepository;
	private final ActionItemRepository actionItemRepository;
	private final MentorProfileRepository mentorProfileRepository;
	private final MeetingNoteRepository meetingNoteRepository;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final TeamChangeRequestRepository teamChangeRequestRepository;
	private final ProgramParticipantCounts participantCounts;
	private final ProgramWorkBlockers workBlockers;
	private final ProgramFeatureAccess featureAccess;
	private final CoordinatorPeerOverviewService peerOverview;

	public enum HealthBucket {
		HEALTHY,
		FOLLOW_UP,
		RISKY
	}

	/**
	 * Risky once the team has gone {@code staleAfterDays} without meeting its mentor; needs follow-up once
	 * the target meeting interval has passed or the team has an open bottleneck or overdue action.
	 */
	public static HealthBucket classify(long daysSinceContact, boolean hasOpenIssue, int meetingFrequencyDays,
			int staleAfterDays) {
		if (daysSinceContact >= staleAfterDays) {
			return HealthBucket.RISKY;
		}
		if (daysSinceContact >= meetingFrequencyDays || hasOpenIssue) {
			return HealthBucket.FOLLOW_UP;
		}
		return HealthBucket.HEALTHY;
	}

	@Transactional(readOnly = true)
	public List<CoordinatorProgramResponse> list(UUID actorId) {
		AppUser actor = requireCoordinatorOrAdmin(actorId);
		List<Program> programs = managedPrograms(actor);
		Snapshot snapshot = snapshot(programs);
		Map<UUID, ProgramCountsResponse> counts = participantCounts.of(programs);
		return programs.stream()
				.map(program -> summarize(program, snapshot, counts, featureAccess.of(actor, program)))
				.toList();
	}

	@Transactional(readOnly = true)
	public CoordinatorProgramResponse.Detail detail(UUID actorId, UUID programId) {
		Program program = requireManagedProgram(actorId, programId);
		return detailOf(actorId, program);
	}

	@Transactional
	public CoordinatorProgramResponse.Detail updateDetails(
			UUID actorId,
			UUID programId,
			UpdateProgramDetailsRequest request) {
		Program program = requireSettingsEditor(actorId, programId);
		requireOrderedDates(request.startDate(), request.endDate(), "The program cannot end before it starts.");
		program.setName(request.name().trim());
		program.setDescription(blankToNull(request.description()));
		program.setStartDate(request.startDate());
		program.setEndDate(request.endDate());
		if (request.meetingFrequencyDays() != null) {
			program.setMeetingFrequencyDays(request.meetingFrequencyDays());
		}
		if (request.staleAfterDays() != null) {
			program.setStaleAfterDays(request.staleAfterDays());
		}
		if (request.meetingNoteRequired() != null) {
			program.setMeetingNoteRequired(request.meetingNoteRequired());
		}
		if (request.autoMatchSuggestions() != null) {
			program.setAutoMatchSuggestions(request.autoMatchSuggestions());
		}
		if (request.defaultMentorCapacity() != null) {
			program.setDefaultMentorCapacity(request.defaultMentorCapacity());
		}
		if (request.communicationGapDays() != null) {
			program.setCommunicationGapDays(request.communicationGapDays());
		}
		if (request.bottleneckFlagDays() != null) {
			program.setBottleneckFlagDays(request.bottleneckFlagDays());
		}
		if (request.eligibleEmailDomain() != null) {
			program.setEligibleEmailDomain(EmailDomains.normalizeDomain(request.eligibleEmailDomain()));
		}
		if (request.rosterOnly() != null) {
			program.setRosterOnly(request.rosterOnly());
		}
		if (request.inactiveAfterDays() != null) {
			program.setInactiveAfterDays(request.inactiveAfterDays());
		}
		if (request.iskurHoursMinPercent() != null) {
			program.setIskurHoursMinPercent(request.iskurHoursMinPercent());
		}
		if (request.unansweredMessageDays() != null) {
			program.setUnansweredMessageDays(request.unansweredMessageDays());
		}
		if (program.has(ProgramFeature.PEER_MENTORING)) {
			program.setIndividualMentees(true);
		} else if (request.individualMentees() != null) {
			program.setIndividualMentees(request.individualMentees());
		}
		programRepository.save(program);
		return detailOf(actorId, program);
	}

	@Transactional
	public CoordinatorProgramResponse.Detail replacePhases(
			UUID actorId,
			UUID programId,
			ReplaceProgramPhasesRequest request) {
		Program program = requireSettingsEditor(actorId, programId);
		writePhases(programId, request.phases());
		attachSyllabus(program, actorId, request.syllabusDocumentId());
		return detailOf(actorId, program);
	}

	/**
	 * Replaces the program's phases with {@code inputs}, in that order. A phase is kept, and updated in place, when
	 * its id is sent back, so whatever points at it (Süreç assignments and rounds) stays linked; the rest are new,
	 * and saved phases left out are deleted.
	 */
	public void writePhases(UUID programId, List<ReplaceProgramPhasesRequest.PhaseInput> inputs) {
		for (ReplaceProgramPhasesRequest.PhaseInput input : inputs) {
			requireOrderedDates(input.startDate(), input.endDate(), "A phase cannot end before it starts.");
		}
		Map<UUID, ProgramPhase> saved = new HashMap<>();
		programPhaseRepository.findByProgramIdOrderByPositionAsc(programId)
				.forEach(phase -> saved.put(phase.getId(), phase));
		Set<UUID> kept = new HashSet<>();
		for (ReplaceProgramPhasesRequest.PhaseInput input : inputs) {
			if (input.id() != null && saved.containsKey(input.id())) {
				kept.add(input.id());
			}
		}
		programPhaseRepository
				.deleteAll(saved.values().stream().filter(phase -> !kept.contains(phase.getId())).toList());
		// Positions are unique per program and Hibernate runs inserts before updates; parking the kept phases on
		// negative positions first lets every row take its new place without a collision.
		int parked = -1;
		for (ProgramPhase phase : saved.values()) {
			if (kept.contains(phase.getId())) {
				phase.setPosition(parked--);
			}
		}
		programPhaseRepository.flush();
		List<ProgramPhase> phases = new ArrayList<>();
		Set<UUID> placed = new HashSet<>();
		int position = 0;
		for (ReplaceProgramPhasesRequest.PhaseInput input : inputs) {
			// The same id sent twice keeps the phase once; the second becomes a new phase.
			ProgramPhase phase = input.id() != null && kept.contains(input.id()) && placed.add(input.id())
					? saved.get(input.id())
					: null;
			if (phase == null) {
				phase = new ProgramPhase();
				phase.setId(UUID.randomUUID());
				phase.setProgramId(programId);
			}
			phase.setName(input.name().trim());
			phase.setPosition(position++);
			phase.setStartDate(input.startDate());
			phase.setEndDate(input.endDate());
			phase.setExpectedOutput(blankToNull(input.expectedOutput()));
			phases.add(phase);
		}
		programPhaseRepository.saveAll(phases);
	}

	/**
	 * Links a weekly program (or an older syllabus) the actor uploaded to the program; null leaves the current one.
	 * Someone else's file reads as missing, so its id reveals nothing.
	 */
	public void attachSyllabus(Program program, UUID actorId, UUID documentId) {
		if (documentId == null || documentId.equals(program.getSyllabusDocumentId())) {
			return;
		}
		boolean ownProgramFile = storedDocumentRepository.findById(documentId)
				.filter(document -> actorId.equals(document.getUserId()) && isProgramFile(document.getKind()))
				.isPresent();
		if (!ownProgramFile) {
			throw new ResourceNotFoundException("Syllabus not found: " + documentId);
		}
		program.setSyllabusDocumentId(documentId);
		programRepository.save(program);
	}

	private static boolean isProgramFile(DocumentKind kind) {
		return kind == DocumentKind.WEEKLY_PROGRAM || kind == DocumentKind.SYLLABUS;
	}

	/**
	 * Switches a semester's features to exactly {@code features}. The admin may do it until the semester is
	 * completed, its coordinators only while it is a draft. Switching on is always allowed; switching off is refused
	 * while that feature still has open work, which the refusal lists, so nobody's work ends without a word. A running
	 * semester may not become a second one of a kind that already runs: students join the one of their kind.
	 */
	@Transactional
	public CoordinatorProgramResponse.Detail setFeatures(UUID actorId, UUID programId, Set<ProgramFeature> features) {
		AppUser actor = requireCoordinatorOrAdmin(actorId);
		// As a launch does, before the program is read: which kinds run cannot change between the check and the save.
		List<Program> semesters = programRepository.lockAllOfType(ProgramType.SEMESTER);
		Program program = requireEditableProgram(actorId, programId);
		if (program.getProgramType() != ProgramType.SEMESTER) {
			throw new InvalidRequestException(Texts.forRequest("error.programFeaturesSemesterOnly"));
		}
		if (!ProgramFeature.validSet(features)) {
			throw new InvalidRequestException(Texts.forRequest("error.programFeaturesInvalid"),
					ProgramFeature.INVALID_SET_CODE);
		}
		if (!actor.has(UserRole.ADMIN) && program.getStatus() != ProgramStatus.DRAFT) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.programFeaturesDraftOnly"));
		}
		ProgramKind kind = ProgramKind.of(features);
		if (program.getStatus() == ProgramStatus.ACTIVE && kind != program.kind()) {
			requireNoneRunning(semesters, kind);
		}
		boolean becomesPeerProgram = kind == ProgramKind.PEER_MENTORING && kind != program.kind();
		Set<ProgramFeature> before = program.features();
		Set<ProgramFeature> switchedOff = EnumSet.noneOf(ProgramFeature.class);
		switchedOff.addAll(before);
		switchedOff.removeAll(features);
		List<ProgramBlocker> blockers = workBlockers.forSwitchOff(program, switchedOff);
		if (!blockers.isEmpty()) {
			throw new ProgramWorkOpenException(Texts.forRequest("error.programFeatureWorkOpen"), blockers);
		}
		program.setFeatures(features);
		if (becomesPeerProgram && program.getStatus() == ProgramStatus.ACTIVE) {
			// As at a first launch: the coordinator opens the requests.
			program.setPeerRequestsOpen(false);
		}
		if (program.has(ProgramFeature.PEER_MENTORING)) {
			program.setIndividualMentees(true);
		}
		programRepository.save(program);
		log.info("Program {} features changed from {} to {} by {}", programId, before, program.features(), actorId);
		return detailOf(actorId, program);
	}

	/**
	 * Opens or closes mentee requests of a running peer mentoring program outside İŞKUR. Closing stops new requests
	 * only: open ones and matches go on, and the coordinator may still match by hand.
	 */
	@Transactional
	public CoordinatorProgramResponse.Detail setPeerRequestsOpen(UUID actorId, UUID programId, boolean open) {
		requireCoordinatorOrAdmin(actorId);
		// A launch may be completing this semester: without the lock this save would bring it back.
		programRepository.lockAllOfType(ProgramType.SEMESTER);
		Program program = requireSettingsEditor(actorId, programId);
		requireAssigned(actorId, program, ProgramFeature.PEER_MENTORING);
		if (program.kind() != ProgramKind.PEER_MENTORING || program.getStatus() != ProgramStatus.ACTIVE) {
			throw new InvalidRequestException(Texts.forRequest("error.peerRequestsSwitchUnavailable"));
		}
		program.setPeerRequestsOpen(open);
		programRepository.save(program);
		log.info("Program {} mentee requests {} by {}", programId, open ? "opened" : "closed", actorId);
		return detailOf(actorId, program);
	}

	private static void requireNoneRunning(List<Program> semesters, ProgramKind kind) {
		if (semesters.stream().anyMatch(other -> other.getStatus() == ProgramStatus.ACTIVE && other.kind() == kind)) {
			throw new ConflictException(Texts.forRequest("error.semesterOfKindRunning"), SEMESTER_OF_KIND_RUNNING);
		}
	}

	/**
	 * A completed semester comes back only while no other of its kind runs; {@code semesters} were read under the lock.
	 */
	static void requireMayComeBack(List<Program> semesters, Program program) {
		if (program.getStatus() == ProgramStatus.COMPLETED && program.getProgramType() == ProgramType.SEMESTER) {
			requireNoneRunning(semesters, program.kind());
		}
	}

	/** Taslak → Aktif. Only an admin launches, and only a program with an approved coordinator to run it. */
	@Transactional
	public CoordinatorProgramResponse.Detail launch(UUID actorId, UUID programId) {
		AdminAccess.requireAdmin(requireCoordinatorOrAdmin(actorId));
		Program program = requireManagedProgram(actorId, programId);
		if (program.getStatus() != ProgramStatus.DRAFT) {
			throw new InvalidRequestException("This program has already been launched.");
		}
		boolean staffed = ProgramCoordination.runners(program, programCoordinatorRepository, appUserRepository)
				.stream()
				.anyMatch(user -> user.has(UserRole.COORDINATOR)
						&& user.getStatus() == UserAccountStatus.APPROVED);
		if (!staffed) {
			throw new InvalidRequestException("Assign a coordinator before launching the program.");
		}
		program.setStatus(ProgramStatus.ACTIVE);
		programRepository.save(program);
		return detailOf(actorId, program);
	}

	/**
	 * Archiving marks the program COMPLETED, which makes it read-only here. Mentorships are not closed:
	 * they belong to the team and mentor, and may continue in another program. A completed semester does not come back
	 * while another one of its kind runs.
	 */
	@Transactional
	public CoordinatorProgramResponse.Detail setArchived(UUID actorId, UUID programId, boolean archived) {
		requireCoordinatorOrAdmin(actorId);
		List<Program> semesters = programRepository.lockAllOfType(ProgramType.SEMESTER);
		Program program = requireManagedProgram(actorId, programId);
		if (program.getStatus() == ProgramStatus.DRAFT) {
			throw new InvalidRequestException("A draft program is launched by an admin, not archived.");
		}
		if (!archived) {
			requireMayComeBack(semesters, program);
		}
		program.setStatus(archived ? ProgramStatus.COMPLETED : ProgramStatus.ACTIVE);
		programRepository.save(program);
		return detailOf(actorId, program);
	}

	@Transactional(readOnly = true)
	public List<ProgramEventResponse> listEvents(UUID actorId, UUID programId) {
		requireManagedProgram(actorId, programId);
		return programEventRepository.findByProgramIdOrderByStartsAtAsc(programId).stream()
				.map(CoordinatorProgramService::toEvent)
				.toList();
	}

	@Transactional
	public ProgramEventResponse createEvent(UUID actorId, UUID programId, CreateProgramEventRequest request) {
		requireEditableProgram(actorId, programId);
		if (request.endsAt() != null && request.endsAt().isBefore(request.startsAt())) {
			throw new InvalidRequestException("An event cannot end before it starts.");
		}
		ProgramEvent event = new ProgramEvent();
		event.setId(UUID.randomUUID());
		event.setProgramId(programId);
		event.setTitle(request.title().trim());
		event.setKind(request.kind());
		event.setStartsAt(request.startsAt());
		event.setEndsAt(request.endsAt());
		event.setDescription(blankToNull(request.description()));
		event.setCreatedBy(actorId);
		event.setCreatedAt(Instant.now());
		return toEvent(programEventRepository.save(event));
	}

	@Transactional
	public void deleteEvent(UUID actorId, UUID programId, UUID eventId) {
		requireEditableProgram(actorId, programId);
		ProgramEvent event = programEventRepository.findByIdAndProgramId(eventId, programId)
				.orElseThrow(() -> new ResourceNotFoundException("Program event not found: " + eventId));
		programEventRepository.delete(event);
	}

	/**
	 * The coordinator home for one program, or for all of the actor's running programs (completed ones are left
	 * out; an admin sees every program).
	 */
	@Transactional(readOnly = true)
	public CoordinatorOverviewResponse overview(UUID actorId, UUID programId) {
		AppUser actor = requireCoordinatorOrAdmin(actorId);
		List<Program> managed = managedPrograms(actor);
		List<Program> scope = scopeOf(actorId, managed, programId);
		Snapshot snapshot = snapshot(scope);
		List<CoordinatorOverviewResponse.ProgramOption> options = managed.stream()
				.map(program -> new CoordinatorOverviewResponse.ProgramOption(
						program.getId(),
						program.getName(),
						ProgramCalendar.lifecycle(program.getStatus(), program.getStartDate(), snapshot.today())))
				.toList();
		Map<UUID, Program> programOf = new LinkedHashMap<>();
		for (Program program : scope) {
			for (ProgramStartup startup : snapshot.startups().getOrDefault(program.getId(), List.of())) {
				programOf.putIfAbsent(startup.getOrganizationId(), program);
			}
		}
		Set<UUID> organizationIds = programOf.keySet();
		List<Meeting> meetings = programMeetings(scope, snapshot);
		Instant from = snapshot.today().atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
		Instant to = snapshot.today().plusDays(AGENDA_DAYS).atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
		CoordinatorPeerOverviewService.Overview peer = peerOverview.of(actor, scope, snapshot.now(), from, to);
		return new CoordinatorOverviewResponse(
				options,
				overviewMetrics(scope, programOf, snapshot, peer),
				earliest(nextMeeting(meetings, snapshot.now()), peer.nextSession()),
				agenda(scope, organizationIds, meetings, snapshot, peer.agenda()),
				new CoordinatorOverviewResponse.Actions(
						pendingMentors(scope, snapshot),
						awaitingTeamsAcross(scope, snapshot),
						missingNotes(meetings, snapshot.now()),
						peer.reportsToReview(),
						peer.unscheduledMatches(),
						peer.waitingRequests()));
	}

	/** The sooner of the startup side's next meeting and the peer side's next session. */
	private static CoordinatorOverviewResponse.@Nullable NextMeeting earliest(
			CoordinatorOverviewResponse.@Nullable NextMeeting team,
			CoordinatorOverviewResponse.@Nullable NextMeeting peer) {
		if (team == null || peer == null) {
			return team == null ? peer : team;
		}
		return peer.scheduledAt().isBefore(team.scheduledAt()) ? peer : team;
	}

	/** The startup side's numbers plus the peer side's, which a startup program never has. */
	private CoordinatorOverviewResponse.Metrics overviewMetrics(
			List<Program> scope, Map<UUID, Program> programOf, Snapshot snapshot,
			CoordinatorPeerOverviewService.Overview peer) {
		Set<UUID> matchedMentorships = new HashSet<>();
		Set<UUID> mentoredTeams = new HashSet<>();
		Set<UUID> activeMentors = new HashSet<>();
		int stale = 0;
		int bottlenecks = 0;
		for (UUID organizationId : programOf.keySet()) {
			bottlenecks += snapshot.openBottlenecks().getOrDefault(organizationId, List.of()).size();
		}
		for (Program program : scope) {
			for (Mentorship mentorship : programMentorships(snapshot, program)) {
				// One made before V82 has no program and comes up under each of its team's programs.
				if (!MATCHED.contains(mentorship.getStatus()) || !matchedMentorships.add(mentorship.getId())) {
					continue;
				}
				mentoredTeams.add(mentorship.getOrganization().getId());
				activeMentors.add(mentorship.getMentor().getId());
				if (mentorship.getStatus() == MentorshipStatus.ACTIVE
						&& daysSinceContact(mentorship, snapshot) >= program.getStaleAfterDays()) {
					stale++;
				}
			}
		}
		Set<UUID> organizationIds = programOf.keySet();
		int overdue = organizationIds.isEmpty()
				? 0
				: actionItemRepository
						.findByOrganizationIdInAndStatusNotInAndDueDateBefore(organizationIds, CLOSED_ACTIONS,
								snapshot.today())
						.size();
		Instant slowAfter = snapshot.now().minus(SLOW_REPLY_DAYS, ChronoUnit.DAYS);
		Set<UUID> slow = new HashSet<>(peer.slowMentors());
		if (!organizationIds.isEmpty()) {
			mentorshipRequestRepository
					.findByOrganizationIdInAndStatus(organizationIds, MentorshipRequestStatus.PENDING)
					.stream()
					.filter(request -> request.getCreatedAt() != null && request.getCreatedAt().isBefore(slowAfter))
					.forEach(request -> slow.add(request.getMentor().getId()));
		}
		activeMentors.addAll(peer.mentors());
		return new CoordinatorOverviewResponse.Metrics(
				matchedMentorships.size() + peer.activeMatches(),
				mentoredTeams.size() + peer.mentees().size(),
				activeMentors.size(),
				stale + peer.stale(),
				overdue + peer.overdue(),
				bottlenecks + peer.needsCoordinator(),
				slow.size());
	}

	private static CoordinatorOverviewResponse.@Nullable NextMeeting nextMeeting(List<Meeting> meetings, Instant now) {
		Meeting next = meetings.stream()
				.filter(meeting -> meeting.getStatus() == MeetingStatus.SCHEDULED
						&& meeting.getScheduledAt() != null
						&& !meeting.getScheduledAt().isBefore(now)
						&& meeting.getMentor() != null)
				.min(Comparator.comparing(Meeting::getScheduledAt))
				.orElse(null);
		if (next == null) {
			return null;
		}
		UUID mentorId = next.getMentor().getId();
		UUID organizationId = next.getOrganization().getId();
		int sequence = (int) meetings.stream()
				.filter(meeting -> meeting.getStatus() != MeetingStatus.CANCELLED
						&& meeting.getScheduledAt() != null
						&& !meeting.getScheduledAt().isAfter(next.getScheduledAt())
						&& meeting.getMentor() != null
						&& meeting.getMentor().getId().equals(mentorId)
						&& meeting.getOrganization().getId().equals(organizationId))
				.count();
		AppUser founder = next.getOrganization().getFounder();
		return new CoordinatorOverviewResponse.NextMeeting(
				next.getId(),
				meetingTitle(next),
				next.getScheduledAt(),
				next.getDurationMinutes(),
				next.getMeetLink(),
				sequence,
				mentorId,
				next.getMentor().getFullName(),
				next.getMentor().getJobTitle(),
				organizationId,
				next.getOrganization().getName(),
				founder == null ? null : founder.getFullName(),
				false);
	}

	private List<CoordinatorOverviewResponse.AgendaItem> agenda(
			List<Program> scope,
			Set<UUID> organizationIds,
			List<Meeting> meetings,
			Snapshot snapshot,
			List<CoordinatorOverviewResponse.AgendaItem> peerItems) {
		Instant from = snapshot.today().atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
		Instant to = snapshot.today().plusDays(AGENDA_DAYS).atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
		List<CoordinatorOverviewResponse.AgendaItem> items = new ArrayList<>(peerItems);
		for (Meeting meeting : meetings) {
			Instant at = meeting.getScheduledAt();
			if (meeting.getStatus() != MeetingStatus.SCHEDULED || at == null || at.isBefore(from) || !at.isBefore(to)) {
				continue;
			}
			String mentor = meeting.getMentor() == null ? "Mentor" : meeting.getMentor().getFullName();
			items.add(new CoordinatorOverviewResponse.AgendaItem(
					CoordinatorAgendaKind.MEETING,
					meetingTitle(meeting),
					mentor + " ↔ " + meeting.getOrganization().getName(),
					at,
					false));
		}
		Map<UUID, String> programNames = scope.stream().collect(Collectors.toMap(Program::getId, Program::getName));
		if (!scope.isEmpty()) {
			for (ProgramEvent event : programEventRepository.findByProgramIdInAndStartsAtBetweenOrderByStartsAtAsc(
					programNames.keySet(), from, to.minusMillis(1))) {
				items.add(new CoordinatorOverviewResponse.AgendaItem(
						event.getKind() == ProgramEventKind.DEADLINE
								? CoordinatorAgendaKind.DEADLINE
								: CoordinatorAgendaKind.EVENT,
						event.getTitle(),
						programNames.get(event.getProgramId()),
						event.getStartsAt(),
						false));
			}
		}
		if (!organizationIds.isEmpty()) {
			for (ActionItem item : actionItemRepository.findByOrganizationIdInAndStatusNotInAndDueDateBetween(
					organizationIds, CLOSED_ACTIONS, snapshot.today(), snapshot.today().plusDays(AGENDA_DAYS - 1))) {
				items.add(new CoordinatorOverviewResponse.AgendaItem(
						CoordinatorAgendaKind.ACTION,
						item.getTitle(),
						item.getOrganization().getName(),
						item.getDueDate().atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant(),
						true));
			}
		}
		return items.stream()
				.sorted(Comparator.comparing(CoordinatorOverviewResponse.AgendaItem::at))
				.limit(AGENDA_LIMIT)
				.toList();
	}

	private List<CoordinatorOverviewResponse.PendingMentor> pendingMentors(List<Program> scope, Snapshot snapshot) {
		record Waiting(ProgramMentor membership, Program program) {
		}
		List<Waiting> pending = new ArrayList<>();
		for (Program program : scope) {
			for (ProgramMentor membership : snapshot.mentors().getOrDefault(program.getId(), List.of())) {
				if (membership.getStatus() == ProgramMentorStatus.PENDING) {
					pending.add(new Waiting(membership, program));
				}
			}
		}
		if (pending.isEmpty()) {
			return List.of();
		}
		Map<UUID, AppUser> mentors = appUserRepository
				.findAllById(pending.stream().map(waiting -> waiting.membership().getMentorId())
						.collect(Collectors.toSet()))
				.stream()
				.collect(Collectors.toMap(AppUser::getId, Function.identity()));
		return pending.stream()
				.map(waiting -> {
					ProgramMentor membership = waiting.membership();
					Program program = waiting.program();
					AppUser mentor = mentors.get(membership.getMentorId());
					LocalDate since = membership.getCreatedAt() == null
							? snapshot.today()
							: membership.getCreatedAt().atZone(MeetingSlotTimes.APP_ZONE).toLocalDate();
					return new CoordinatorOverviewResponse.PendingMentor(
							membership.getMentorId(),
							mentor == null ? "Mentor" : mentor.getFullName(),
							program.getId(),
							program.getName(),
							(int) Math.max(0, ChronoUnit.DAYS.between(since, snapshot.today())));
				})
				.sorted(Comparator.comparingInt(CoordinatorOverviewResponse.PendingMentor::waitingDays).reversed())
				.toList();
	}

	private List<CoordinatorOverviewResponse.AwaitingTeam> awaitingTeamsAcross(List<Program> scope, Snapshot snapshot) {
		List<CoordinatorOverviewResponse.AwaitingTeam> teams = new ArrayList<>();
		for (Program program : scope) {
			for (ProgramStartup startup : awaitingMatch(
					program, snapshot.startups().getOrDefault(program.getId(), List.of()), snapshot)) {
				teams.add(new CoordinatorOverviewResponse.AwaitingTeam(
						startup.getOrganizationId(),
						organizationName(snapshot, startup.getOrganizationId()),
						program.getId(),
						program.getName(),
						waitingDays(startup, snapshot.today())));
			}
		}
		teams.sort(Comparator.comparingInt(CoordinatorOverviewResponse.AwaitingTeam::waitingDays).reversed());
		return teams;
	}

	/** Meetings of the last two weeks that happened but left no written trace: no notes, outcomes or live note. */
	private List<CoordinatorOverviewResponse.MissingNote> missingNotes(List<Meeting> meetings, Instant now) {
		Instant since = now.minus(MISSING_NOTE_DAYS, ChronoUnit.DAYS);
		List<Meeting> recent = meetings.stream()
				.filter(meeting -> meeting.getStatus() != MeetingStatus.CANCELLED
						&& meeting.getScheduledAt() != null
						&& meeting.getScheduledAt().isBefore(now)
						&& !meeting.getScheduledAt().isBefore(since)
						&& isBlank(meeting.getNotes())
						&& isBlank(meeting.getOutcomes()))
				.toList();
		if (recent.isEmpty()) {
			return List.of();
		}
		Set<UUID> withLiveNotes = meetingNoteRepository
				.findByMeetingIdIn(recent.stream().map(Meeting::getId).toList())
				.stream()
				.filter(note -> !isBlank(note.getContent()))
				.map(note -> note.getMeeting().getId())
				.collect(Collectors.toSet());
		return recent.stream()
				.filter(meeting -> !withLiveNotes.contains(meeting.getId()))
				.map(meeting -> new CoordinatorOverviewResponse.MissingNote(
						meeting.getId(),
						meeting.getScheduledAt(),
						meeting.getMentor() == null ? "Mentor" : meeting.getMentor().getFullName(),
						meeting.getOrganization().getName()))
				.toList();
	}

	static String meetingTitle(Meeting meeting) {
		return isBlank(meeting.getAgenda()) ? Texts.forRequest("label.mentorshipMeeting") : meeting.getAgenda().trim();
	}

	static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

	private CoordinatorProgramResponse.Detail detailOf(UUID actorId, Program program) {
		Snapshot snapshot = snapshot(List.of(program));
		AppUser actor = domainLookupService.requireUser(actorId);
		Set<ProgramFeature> access = featureAccess.of(actor, program);
		CoordinatorProgramResponse summary = summarize(program, snapshot, participantCounts.of(List.of(program)),
				access);
		List<ProgramStartup> startups = snapshot.startups().getOrDefault(program.getId(), List.of());
		List<ProgramStartup> awaiting = awaitingMatch(program, startups, snapshot);
		List<CoordinatorProgramResponse.AwaitingTeam> awaitingTeams = awaiting.stream()
				.map(startup -> new CoordinatorProgramResponse.AwaitingTeam(
						startup.getOrganizationId(),
						organizationName(snapshot, startup.getOrganizationId()),
						waitingDays(startup, snapshot.today())))
				.sorted(Comparator.comparingInt(CoordinatorProgramResponse.AwaitingTeam::waitingDays).reversed())
				.limit(AWAITING_TEAM_LIMIT)
				.toList();
		Instant startOfToday = snapshot.today().atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
		List<ProgramEventResponse> upcoming = programEventRepository
				.findByProgramIdInAndStartsAtGreaterThanEqualOrderByStartsAtAsc(List.of(program.getId()), startOfToday)
				.stream()
				.limit(UPCOMING_EVENT_LIMIT)
				.map(CoordinatorProgramService::toEvent)
				.toList();
		return new CoordinatorProgramResponse.Detail(
				summary,
				new CoordinatorProgramResponse.Rules(
						program.getMeetingFrequencyDays(),
						program.getStaleAfterDays(),
						program.isMeetingNoteRequired(),
						program.isAutoMatchSuggestions(),
						program.getDefaultMentorCapacity(),
						program.getCommunicationGapDays(),
						program.getBottleneckFlagDays(),
						program.getEligibleEmailDomain(),
						program.isRosterOnly(),
						program.isIndividualMentees(),
						program.getInactiveAfterDays(),
						program.getIskurHoursMinPercent(),
						program.getUnansweredMessageDays()),
				health(program, snapshot),
				awaitingTeams,
				upcoming,
				new CoordinatorProgramResponse.TeamDistribution(startups.size() - awaiting.size(), awaiting.size()),
				mentorDistribution(program, snapshot.mentors().getOrDefault(program.getId(), List.of())),
				coordinatorsOf(program),
				missingNotes(programMeetings(List.of(program), snapshot), snapshot.now()).size(),
				syllabusOf(program),
				pendingApprovalCount(program.getId()),
				peerDetail(actor, program, access, snapshot));
	}

	/** The Genel bakış of a running peer program, from the same numbers as the coordinator home; null otherwise. */
	private CoordinatorProgramResponse.@Nullable PeerDetail peerDetail(AppUser actor, Program program,
			Set<ProgramFeature> access, Snapshot snapshot) {
		if (program.getStatus() != ProgramStatus.ACTIVE || !program.has(ProgramFeature.PEER_MENTORING)
				|| !access.contains(ProgramFeature.PEER_MENTORING)) {
			return null;
		}
		Instant now = snapshot.now();
		// An empty window: Genel bakış shows no agenda.
		CoordinatorPeerOverviewService.Overview peer = peerOverview.of(actor, List.of(program), now, now, now);
		Set<UUID> pool = snapshot.mentors().getOrDefault(program.getId(), List.of()).stream()
				.filter(membership -> membership.getStatus() == ProgramMentorStatus.ACCEPTED)
				.map(ProgramMentor::getMentorId)
				.collect(Collectors.toSet());
		int withMatches = (int) pool.stream().filter(peer.mentors()::contains).count();
		return new CoordinatorProgramResponse.PeerDetail(
				peer.activeMatches(),
				Math.max(0, peer.activeMatches() - peer.stale() - peer.unscheduledNotStale()),
				peer.unscheduledNotStale(),
				peer.stale(),
				peer.mentees().size(),
				peer.waitingMentees().size(),
				withMatches,
				pool.size() - withMatches,
				peer.reportsToReview().size(),
				peer.unscheduledMatches().size(),
				peer.waitingRequests().size(),
				peerOverview.nextReportDue(now),
				program.kind() == ProgramKind.PEER_MENTORING ? program.isPeerRequestsOpen() : null);
	}

	/**
	 * Everything the Onaylar tab lists as waiting for the coordinator: students who signed up, mentors who asked to
	 * join, startups awaiting approval and team change requests. Counted, not loaded; see ProgramApprovalService.
	 */
	int pendingApprovalCount(UUID programId) {
		long people = appUserRepository.countByProgramIdAndPermissionAndStatus(programId, UserRole.MENTEE,
				UserAccountStatus.PENDING);
		long mentors = programMentorRepository.countByProgramIdAndStatusAndInvitedBy(programId,
				ProgramMentorStatus.PENDING, ProgramMentorInvitedBy.MENTOR);
		long startups = organizationRepository.countInProgramByApprovalStatus(programId, UserAccountStatus.PENDING);
		long teamChanges = teamChangeRequestRepository.countByProgramIdAndStatus(programId, TeamChangeStatus.PENDING);
		return Math.toIntExact(people + mentors + startups + teamChanges);
	}

	private CoordinatorProgramResponse.@Nullable Syllabus syllabusOf(Program program) {
		if (program.getSyllabusDocumentId() == null) {
			return null;
		}
		return storedDocumentRepository.findById(program.getSyllabusDocumentId())
				.map(document -> new CoordinatorProgramResponse.Syllabus(
						document.getId(), document.getOriginalFilename(), document.getSizeBytes(),
						document.getCreatedAt(),
						document.getKind()))
				.orElse(null);
	}

	/** The creator first when it is a coordinator (an admin who created the program is not), then the added ones. */
	public List<CoordinatorProgramResponse.CoordinatorRef> coordinatorsOf(Program program) {
		List<UUID> ids = ProgramCoordination.coordinatorIds(program, programCoordinatorRepository);
		Map<UUID, AppUser> users = appUserRepository.findAllById(ids).stream()
				.collect(Collectors.toMap(AppUser::getId, Function.identity()));
		Map<UUID, List<ProgramFeature>> features = featureAccess.ofCoordinators(program, ids);
		return ids.stream()
				.map(users::get)
				.filter(user -> user != null && user.has(UserRole.COORDINATOR))
				.map(user -> new CoordinatorProgramResponse.CoordinatorRef(
						user.getId(), user.getFullName(), user.getId().equals(program.getCreatedBy()),
						features.getOrDefault(user.getId(), List.of())))
				.toList();
	}

	private CoordinatorProgramResponse summarize(Program program, Snapshot snapshot,
			Map<UUID, ProgramCountsResponse> counts, Set<ProgramFeature> mine) {
		List<ProgramStartup> startups = snapshot.startups().getOrDefault(program.getId(), List.of());
		List<ProgramMentor> mentors = snapshot.mentors().getOrDefault(program.getId(), List.of());
		List<ProgramPhase> phases = snapshot.phases().getOrDefault(program.getId(), List.of());
		List<ProgramStartup> awaiting = awaitingMatch(program, startups, snapshot);
		int activeMentorships = (int) programMentorships(snapshot, program).stream()
				.filter(mentorship -> MATCHED.contains(mentorship.getStatus()))
				.count();
		Integer oldestWaiting = awaiting.stream()
				.map(startup -> waitingDays(startup, snapshot.today()))
				.max(Integer::compare)
				.orElse(null);
		ProgramPhase current = ProgramCalendar.currentPhase(phases, snapshot.today());
		AppUser coordinator = snapshot.coordinators().get(program.getId());
		return new CoordinatorProgramResponse(
				program.getId(),
				program.getName(),
				program.getStatus(),
				ProgramCalendar.lifecycle(program.getStatus(), program.getStartDate(), snapshot.today()),
				program.getProgramType(),
				program.getDescription(),
				program.getStartDate(),
				program.getEndDate(),
				coordinator == null ? program.getCreatedBy() : coordinator.getId(),
				coordinator == null ? null : coordinator.getFullName(),
				startups.size(),
				(int) mentors.stream().filter(m -> m.getStatus() == ProgramMentorStatus.ACCEPTED).count(),
				(int) mentors.stream().filter(m -> m.getStatus() == ProgramMentorStatus.PENDING).count(),
				activeMentorships,
				health(program, snapshot).risky(),
				awaiting.size(),
				oldestWaiting,
				current == null ? null : toPhase(current),
				phases.stream().map(CoordinatorProgramService::toPhase).toList(),
				ProgramCalendar.currentWeek(program.getStartDate(), program.getEndDate(), snapshot.today()),
				ProgramCalendar.totalWeeks(program.getStartDate(), program.getEndDate()),
				counts.getOrDefault(program.getId(), ProgramCountsResponse.NONE),
				List.copyOf(program.features()),
				program.features().stream().filter(mine::contains).toList());
	}

	private CoordinatorProgramResponse.Health health(Program program, Snapshot snapshot) {
		int healthy = 0;
		int followUp = 0;
		int risky = 0;
		Map<String, Set<UUID>> topicTeams = new LinkedHashMap<>();
		// Every mentorship the card counts as active, a team that left the program included.
		for (Mentorship mentorship : programMentorships(snapshot, program)) {
			if (mentorship.getStatus() != MentorshipStatus.ACTIVE) {
				continue;
			}
			UUID organizationId = mentorship.getOrganization().getId();
			List<Bottleneck> openIssues = snapshot.openBottlenecks().getOrDefault(organizationId, List.of());
			boolean hasOpenIssue = !openIssues.isEmpty()
					|| snapshot.overdueActionOrganizations().contains(organizationId);
			HealthBucket bucket = classify(
					daysSinceContact(mentorship, snapshot),
					hasOpenIssue,
					program.getMeetingFrequencyDays(),
					program.getStaleAfterDays());
			switch (bucket) {
			case HEALTHY -> healthy++;
			case FOLLOW_UP -> followUp++;
			case RISKY -> risky++;
			}
			if (bucket != HealthBucket.HEALTHY) {
				for (Bottleneck issue : openIssues) {
					topicTeams.computeIfAbsent(issue.getTitle(), key -> new HashSet<>()).add(organizationId);
				}
			}
		}
		List<CoordinatorProgramResponse.TopicCount> topics = topicTeams.entrySet().stream()
				.map(entry -> new CoordinatorProgramResponse.TopicCount(entry.getKey(), entry.getValue().size()))
				.sorted(Comparator.comparingInt(CoordinatorProgramResponse.TopicCount::teams).reversed())
				.limit(RISKY_TOPIC_LIMIT)
				.toList();
		return new CoordinatorProgramResponse.Health(healthy, followUp, risky, topics);
	}

	private CoordinatorProgramResponse.MentorDistribution mentorDistribution(
			Program program,
			List<ProgramMentor> memberships) {
		int pending = (int) memberships.stream().filter(m -> m.getStatus() == ProgramMentorStatus.PENDING).count();
		List<UUID> accepted = memberships.stream()
				.filter(m -> m.getStatus() == ProgramMentorStatus.ACCEPTED)
				.map(ProgramMentor::getMentorId)
				.toList();
		if (accepted.isEmpty()) {
			return new CoordinatorProgramResponse.MentorDistribution(0, 0, 0, pending);
		}
		// Load and capacity are global: a mentor full from another program is full here too.
		Map<UUID, Long> load = mentorshipRepository.countOrganizationsByMentor(accepted, MATCHED).stream()
				.collect(Collectors.toMap(MentorCount::getMentorId, MentorCount::getTotal));
		Map<UUID, Integer> capacity = new HashMap<>();
		for (MentorProfile profile : mentorProfileRepository.findAllById(accepted)) {
			if (profile.getMenteeCapacity() != null) {
				capacity.put(profile.getId(), profile.getMenteeCapacity());
			}
		}
		int withCapacity = 0;
		int full = 0;
		int idle = 0;
		for (UUID mentorId : accepted) {
			long teams = load.getOrDefault(mentorId, 0L);
			// Same rule as the Mentor Havuzu: the mentor's own limit, otherwise the program's default.
			int limit = capacity.getOrDefault(mentorId, program.getDefaultMentorCapacity());
			if (teams >= limit) {
				full++;
			} else if (teams == 0) {
				idle++;
			} else {
				withCapacity++;
			}
		}
		return new CoordinatorProgramResponse.MentorDistribution(withCapacity, full, idle, pending);
	}

	private List<ProgramStartup> awaitingMatch(Program program, List<ProgramStartup> startups, Snapshot snapshot) {
		return startups.stream()
				.filter(startup -> mentorshipsOf(snapshot, Set.of(program.getId()), startup.getOrganizationId())
						.stream()
						.noneMatch(mentorship -> MATCHED.contains(mentorship.getStatus())))
				.toList();
	}

	static long daysSinceContact(Mentorship mentorship, Snapshot snapshot) {
		Instant lastMeeting = snapshot.lastMeetingByPair().get(
				pairKey(mentorship.getMentor().getId(), mentorship.getOrganization().getId()));
		if (lastMeeting != null) {
			return Math.max(0, ChronoUnit.DAYS.between(lastMeeting, snapshot.now()));
		}
		LocalDate start = mentorship.getStartDate();
		return start == null ? 0 : Math.max(0, ChronoUnit.DAYS.between(start, snapshot.today()));
	}

	private static int waitingDays(ProgramStartup startup, LocalDate today) {
		LocalDate joined = startup.getCreatedAt().atZone(MeetingSlotTimes.APP_ZONE).toLocalDate();
		return (int) Math.max(0, ChronoUnit.DAYS.between(joined, today));
	}

	public Snapshot snapshot(List<Program> programs) {
		Instant now = Instant.now();
		LocalDate today = LocalDate.now(MeetingSlotTimes.APP_ZONE);
		if (programs.isEmpty()) {
			return new Snapshot(today, now, Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
					Map.of(), Map.of(), Set.of());
		}
		List<UUID> programIds = programs.stream().map(Program::getId).toList();
		Map<UUID, AppUser> coordinators = new HashMap<>();
		ProgramCoordination.runners(programs, programCoordinatorRepository, appUserRepository)
				.forEach((programId, runners) -> {
					if (!runners.isEmpty()) {
						coordinators.put(programId, runners.get(0));
					}
				});
		Map<UUID, List<ProgramPhase>> phases = programPhaseRepository.findByProgramIdInOrderByPositionAsc(programIds)
				.stream()
				.collect(Collectors.groupingBy(ProgramPhase::getProgramId));
		Map<UUID, List<ProgramStartup>> startups = programStartupRepository.findByProgramIdIn(programIds).stream()
				.collect(Collectors.groupingBy(ProgramStartup::getProgramId));
		Map<UUID, List<ProgramMentor>> mentors = programMentorRepository.findByProgramIdIn(programIds).stream()
				.collect(Collectors.groupingBy(ProgramMentor::getProgramId));
		Map<UUID, List<UUID>> formerTeams = teamsThatLeft(programIds, startups);
		Set<UUID> organizationIds = new HashSet<>();
		startups.values().forEach(rows -> rows.forEach(row -> organizationIds.add(row.getOrganizationId())));
		formerTeams.values().forEach(organizationIds::addAll);
		if (organizationIds.isEmpty()) {
			return new Snapshot(today, now, coordinators, phases, startups, mentors, Map.of(), Map.of(), Map.of(),
					Map.of(), Map.of(), Set.of());
		}
		Map<UUID, Organization> organizations = organizationRepository.findAllById(organizationIds).stream()
				.collect(Collectors.toMap(Organization::getId, Function.identity()));
		// Startups still waiting for approval are listed only in the program's "Onaylar" tab.
		Map<UUID, List<ProgramStartup>> teams = startups.entrySet().stream()
				.collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().stream()
						.filter(startup -> Optional.ofNullable(organizations.get(startup.getOrganizationId()))
								.map(Organization::isApprovedForProgram)
								.orElse(false))
						.toList()));
		Map<UUID, List<Mentorship>> mentorships = mentorshipRepository.findByOrganizationIdIn(organizationIds).stream()
				.collect(Collectors.groupingBy(mentorship -> mentorship.getOrganization().getId()));
		Map<String, Instant> lastMeeting = new HashMap<>();
		List<Meeting> meetings = meetingRepository.findByOrganizationIdInOrderByScheduledAtDesc(organizationIds);
		for (Meeting meeting : meetings) {
			if (meeting.getStatus() == MeetingStatus.CANCELLED || meeting.getScheduledAt() == null
					|| meeting.getScheduledAt().isAfter(now) || meeting.getMentor() == null) {
				continue;
			}
			lastMeeting.putIfAbsent(
					pairKey(meeting.getMentor().getId(), meeting.getOrganization().getId()),
					meeting.getScheduledAt());
		}
		Map<UUID, List<Bottleneck>> openBottlenecks = bottleneckRepository
				.findByOrganizationIdInAndStatusIn(organizationIds, OPEN_BOTTLENECKS)
				.stream()
				.collect(Collectors.groupingBy(bottleneck -> bottleneck.getOrganization().getId()));
		Set<UUID> overdue = actionItemRepository
				.findByOrganizationIdInAndStatusNotInAndDueDateBefore(organizationIds, CLOSED_ACTIONS, today)
				.stream()
				.map(item -> item.getOrganization().getId())
				.collect(Collectors.toSet());
		return new Snapshot(today, now, coordinators, phases, teams, mentors, organizations, mentorships,
				lastMeeting,
				meetings.stream().collect(Collectors.groupingBy(meeting -> meeting.getOrganization().getId())),
				openBottlenecks, overdue, formerTeams);
	}

	/**
	 * Per program, the teams that made a mentorship in it and are no longer in it: an admin moved them to another
	 * program, or a coordinator removed them. What they did in the program still counts there.
	 */
	private Map<UUID, List<UUID>> teamsThatLeft(List<UUID> programIds, Map<UUID, List<ProgramStartup>> startups) {
		Map<UUID, Set<UUID>> current = new HashMap<>();
		startups.forEach((programId, rows) -> current.put(programId, rows.stream()
				.map(ProgramStartup::getOrganizationId)
				.collect(Collectors.toSet())));
		Map<UUID, List<UUID>> left = new HashMap<>();
		for (MentorshipRepository.ProgramTeam team : mentorshipRepository.findTeamsWithMentorshipIn(programIds)) {
			if (!current.getOrDefault(team.getProgramId(), Set.of()).contains(team.getOrganizationId())) {
				left.computeIfAbsent(team.getProgramId(), id -> new ArrayList<>()).add(team.getOrganizationId());
			}
		}
		return left;
	}

	public List<Program> managedPrograms(AppUser actor) {
		return actor.has(UserRole.ADMIN)
				? programRepository.findAllByOrderByCreatedAtDesc()
				: ProgramCoordination.programsOf(actor.getId(), programRepository, programCoordinatorRepository);
	}

	/** The one program asked for, or every managed program that has not completed. */
	public List<Program> scopeOf(UUID actorId, List<Program> managed, UUID programId) {
		return programId != null
				? List.of(requireManagedProgram(actorId, programId))
				: managed.stream().filter(program -> program.getStatus() != ProgramStatus.COMPLETED).toList();
	}

	/**
	 * A coordinator or an admin whose account is approved. A deactivated coordinator's browser session lives on until
	 * the frontend re-checks it, so the role alone must not open program data.
	 */
	public AppUser requireCoordinatorOrAdmin(UUID actorId) {
		AppUser actor = domainLookupService.requireUser(actorId);
		if (!actor.has(UserRole.COORDINATOR) && !actor.has(UserRole.ADMIN)) {
			throw new InvalidRequestException("Only a coordinator can manage programs.");
		}
		if (actor.getStatus() != UserAccountStatus.APPROVED) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.accountNotApproved"));
		}
		return actor;
	}

	/** Program Ayarları belong to the program's coordinators; an admin only views them. */
	public Program requireSettingsEditor(UUID actorId, UUID programId) {
		if (requireCoordinatorOrAdmin(actorId).has(UserRole.ADMIN)) {
			throw new InvalidRequestException(
					"An admin views program settings; the program's coordinators change them.");
		}
		return requireEditableProgram(actorId, programId);
	}

	private Program requireEditableProgram(UUID actorId, UUID programId) {
		Program program = requireManagedProgram(actorId, programId);
		if (program.getStatus() == ProgramStatus.COMPLETED) {
			throw new InvalidRequestException("This program is archived; restore it before changing it.");
		}
		return program;
	}

	/**
	 * For a screen of one feature of a program the caller runs: a semester that has it switched off is a 400, and a
	 * semester coordinator who was not given it a 403. Programs of the other types are left as they were.
	 */
	public void requireAssigned(UUID actorId, Program program, ProgramFeature feature) {
		if (program.has(feature)) {
			featureAccess.requireAssigned(actorId, program, feature);
		} else if (program.getProgramType() == ProgramType.SEMESTER) {
			throw new InvalidRequestException(Texts.forRequest("error.programFeatureOff"));
		}
	}

	public Program requireManagedProgram(UUID actorId, UUID programId) {
		AppUser actor = requireCoordinatorOrAdmin(actorId);
		Program program = programRepository.findById(programId)
				.orElseThrow(() -> new ResourceNotFoundException("Program not found: " + programId));
		if (!actor.has(UserRole.ADMIN)
				&& !ProgramCoordination.coordinates(program, actor.getId(), programCoordinatorRepository)) {
			throw new InvalidRequestException("Only the program coordinator can change this program.");
		}
		return program;
	}

	private static void requireOrderedDates(LocalDate start, LocalDate end, String message) {
		if (start != null && end != null && end.isBefore(start)) {
			throw new InvalidRequestException(message);
		}
	}

	/** The team's mentorships that count in these programs: the ones made there, plus older ones made before V82. */
	static List<Mentorship> mentorshipsOf(Snapshot snapshot, Set<UUID> programIds, UUID organizationId) {
		return snapshot.mentorships().getOrDefault(organizationId, List.of()).stream()
				.filter(mentorship -> countsIn(mentorship, programIds))
				.toList();
	}

	/** A mentorship belongs to the program it was made in; one made before V82 has none and counts in each. */
	static boolean countsIn(Mentorship mentorship, Set<UUID> programIds) {
		return mentorship.getProgram() == null || programIds.contains(mentorship.getProgram().getId());
	}

	/**
	 * The program's mentorships: its teams' own (see {@link #mentorshipsOf}), and the ones a team made here before
	 * it left the program. A former team's mentorship with no program does not count: the team is not here.
	 */
	static List<Mentorship> programMentorships(Snapshot snapshot, Program program) {
		List<Mentorship> all = new ArrayList<>();
		for (ProgramStartup startup : snapshot.startups().getOrDefault(program.getId(), List.of())) {
			all.addAll(mentorshipsOf(snapshot, Set.of(program.getId()), startup.getOrganizationId()));
		}
		for (UUID organizationId : snapshot.formerTeams().getOrDefault(program.getId(), List.of())) {
			snapshot.mentorships().getOrDefault(organizationId, List.of()).stream()
					.filter(mentorship -> mentorship.getProgram() != null
							&& mentorship.getProgram().getId().equals(program.getId()))
					.forEach(all::add);
		}
		return all;
	}

	/** The teams whose meetings can count in the program: the ones in it, then the ones that left it. */
	static List<UUID> activityTeams(Snapshot snapshot, Program program) {
		List<UUID> teams = new ArrayList<>();
		snapshot.startups().getOrDefault(program.getId(), List.of())
				.forEach(startup -> teams.add(startup.getOrganizationId()));
		teams.addAll(snapshot.formerTeams().getOrDefault(program.getId(), List.of()));
		return teams;
	}

	/** Whether the meeting counts in the program (see {@link ProgramActivity#countsIn}). */
	static boolean countsIn(Meeting meeting, Program program, Snapshot snapshot) {
		UUID organizationId = meeting.getOrganization().getId();
		boolean teamIsIn = snapshot.startups().getOrDefault(program.getId(), List.of()).stream()
				.anyMatch(startup -> startup.getOrganizationId().equals(organizationId));
		return ProgramActivity.countsIn(meeting, program.getId(), teamIsIn,
				snapshot.mentorships().getOrDefault(organizationId, List.of()));
	}

	/** The meetings that count in these programs, newest first; each once. */
	static List<Meeting> programMeetings(List<Program> programs, Snapshot snapshot) {
		Map<UUID, Meeting> meetings = new LinkedHashMap<>();
		for (Program program : programs) {
			for (UUID organizationId : activityTeams(snapshot, program)) {
				for (Meeting meeting : snapshot.meetingsByOrganization().getOrDefault(organizationId, List.of())) {
					if (countsIn(meeting, program, snapshot)) {
						meetings.putIfAbsent(meeting.getId(), meeting);
					}
				}
			}
		}
		return meetings.values().stream()
				.sorted(Comparator.comparing(
						Meeting::getScheduledAt, Comparator.nullsLast(Comparator.reverseOrder())))
				.toList();
	}

	static String organizationName(Snapshot snapshot, UUID organizationId) {
		Organization organization = snapshot.organizations().get(organizationId);
		return organization == null ? Texts.forRequest("label.team") : organization.getName();
	}

	private static @Nullable String blankToNull(@Nullable String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}

	static String pairKey(UUID mentorId, UUID organizationId) {
		return mentorId + ":" + organizationId;
	}

	private static ProgramPhaseResponse toPhase(ProgramPhase phase) {
		return new ProgramPhaseResponse(
				phase.getId(), phase.getName(), phase.getPosition(), phase.getStartDate(), phase.getEndDate(),
				phase.getExpectedOutput());
	}

	private static ProgramEventResponse toEvent(ProgramEvent event) {
		return new ProgramEventResponse(
				event.getId(),
				event.getProgramId(),
				event.getTitle(),
				event.getKind(),
				event.getStartsAt(),
				event.getEndsAt(),
				event.getDescription());
	}

	/**
	 * Everything the summaries need, fetched once per call for a set of programs. {@code coordinators}: the
	 * coordinator each program names, by program id. {@code formerTeams}: per program, the teams that made a
	 * mentorship in it and have since left it (see {@link #programMentorships}).
	 */
	public record Snapshot(
			LocalDate today,
			Instant now,
			Map<UUID, AppUser> coordinators,
			Map<UUID, List<ProgramPhase>> phases,
			Map<UUID, List<ProgramStartup>> startups,
			Map<UUID, List<ProgramMentor>> mentors,
			Map<UUID, Organization> organizations,
			Map<UUID, List<Mentorship>> mentorships,
			Map<String, Instant> lastMeetingByPair,
			Map<UUID, List<Meeting>> meetingsByOrganization,
			Map<UUID, List<Bottleneck>> openBottlenecks,
			Set<UUID> overdueActionOrganizations,
			Map<UUID, List<UUID>> formerTeams) {

		/** A snapshot of programs that no team has left. */
		public Snapshot(
				LocalDate today,
				Instant now,
				Map<UUID, AppUser> coordinators,
				Map<UUID, List<ProgramPhase>> phases,
				Map<UUID, List<ProgramStartup>> startups,
				Map<UUID, List<ProgramMentor>> mentors,
				Map<UUID, Organization> organizations,
				Map<UUID, List<Mentorship>> mentorships,
				Map<String, Instant> lastMeetingByPair,
				Map<UUID, List<Meeting>> meetingsByOrganization,
				Map<UUID, List<Bottleneck>> openBottlenecks,
				Set<UUID> overdueActionOrganizations) {
			this(today, now, coordinators, phases, startups, mentors, organizations, mentorships, lastMeetingByPair,
					meetingsByOrganization, openBottlenecks, overdueActionOrganizations, Map.of());
		}
	}
}
