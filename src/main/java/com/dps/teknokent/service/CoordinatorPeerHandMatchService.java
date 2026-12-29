package com.dps.teknokent.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.IdentityKind;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateMentorshipRequestSubmission;
import com.dps.teknokent.dto.requests.CreatePeerHandMatchRequest;
import com.dps.teknokent.dto.responses.MentorAvailabilitySlotResponse;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.dto.responses.PeerHandMatchCandidatesResponse;
import com.dps.teknokent.dto.responses.PeerHandMatchResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.InstitutionPerson;
import com.dps.teknokent.entity.MeetingProposal;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.InstitutionPersonRepository;
import com.dps.teknokent.repository.MentorCount;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * "Yeni eşleşme": a coordinator pairs a student of a program they run with one of its peer mentors, and proposes one
 * of the mentor's free times for the first session. The match is an accepted peer request made for the student, as
 * if the mentor had accepted their request, so every peer screen and Akran eşleşmeleri list it; the time is a meeting
 * proposal both students answer ({@link PeerMeetingProposalService}). The coordinator may also end any peer match of
 * their program. Every path is the program's named-report gate: its coordinators who run peer mentoring, and admins.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CoordinatorPeerHandMatchService {

	/**
	 * What a match the coordinator left no note on says to both students, stored like the other texts saved for
	 * people to read (in Turkish).
	 */
	static final String DEFAULT_SUMMARY = "Koordinatör eşleştirmesi";

	/** {@code notification.body} is VARCHAR(500); the mail carries the whole text. */
	private static final int NOTIFICATION_BODY_MAX = 500;

	private static final Set<MentorshipRequestStatus> LIVE = EnumSet.of(MentorshipRequestStatus.ACCEPTED,
			MentorshipRequestStatus.PENDING, MentorshipRequestStatus.MORE_INFO_REQUESTED,
			MentorshipRequestStatus.COUNTER_PROPOSED);

	private final ProgramReportService programReportService;
	private final MenteeProgramService menteeProgramService;
	private final ProgramPeerCategoryService programPeerCategoryService;
	private final MentorProfileService mentorProfileService;
	private final MentorProfileRepository mentorProfileRepository;
	private final AppUserRepository users;
	private final InstitutionPersonRepository people;
	private final MentorshipRequestRepository requests;
	private final PersonalTeamService personalTeamService;
	private final MentorSlotHolds holds;
	private final PeerMeetingProposalService peerProposals;
	private final PeerCancellationService peerCancellations;
	private final NotificationService notifications;
	private final MailService mail;

	/** The program's students and peer mentors, with what the screen warns about. */
	@Transactional(readOnly = true)
	public PeerHandMatchCandidatesResponse candidates(UUID actorId, UUID programId) {
		Program program = programReportService.requireNamedReportReader(actorId, programId);
		Set<PeerTopicCategory> active = programPeerCategoryService.activeIn(program.getId());
		List<AppUser> studentUsers = users.findByProgramIdAndPermissionAndStatusOrderByCreatedAtAsc(program.getId(),
				UserRole.MENTEE, UserAccountStatus.APPROVED);
		List<MentorProfileResponse> mentorProfiles = mentorProfileService.findAmongExcept(
				menteeProgramService.acceptedMentorIds(program.getId()), actorId);
		Map<UUID, InstitutionPerson> directory = directory(
				Stream.concat(studentUsers.stream().map(AppUser::getId),
						mentorProfiles.stream().map(MentorProfileResponse::id)).toList());

		Map<UUID, List<MentorshipRequest>> byRequester = requests
				.findByProgramIdInAndStatusIn(List.of(program.getId()), LIVE).stream()
				.filter(request -> PeerTopicCategory.fromText(request.getSupportArea()) != null)
				.collect(Collectors.groupingBy(request -> request.getRequester().getId()));
		List<PeerHandMatchCandidatesResponse.Student> students = studentUsers.stream()
				.filter(user -> isStudent(user, directory))
				.map(user -> {
					List<MentorshipRequest> own = byRequester.getOrDefault(user.getId(), List.of());
					int accepted = (int) own.stream()
							.filter(request -> request.getStatus() == MentorshipRequestStatus.ACCEPTED).count();
					return new PeerHandMatchCandidatesResponse.Student(user.getId(), user.getFullName(),
							departmentOf(user.getId(), directory), accepted, own.size() - accepted);
				})
				.toList();

		Map<UUID, AppUser> mentorUsers = users.findAllById(mentorProfiles.stream().map(MentorProfileResponse::id)
				.toList()).stream().collect(Collectors.toMap(AppUser::getId, Function.identity()));
		List<UUID> mentorIds = mentorProfiles.stream().map(MentorProfileResponse::id).toList();
		Set<UUID> notAccepting = mentorProfiles.isEmpty() ? Set.of()
				: mentorProfileRepository.findIdsNotAcceptingRequests(mentorIds);
		Map<UUID, Long> mentoring = activeMentees(mentorIds);
		List<PeerHandMatchCandidatesResponse.Mentor> mentors = mentorProfiles.stream()
				.filter(profile -> Optional.ofNullable(mentorUsers.get(profile.id()))
						.filter(user -> isPeerMentor(user, directory)).isPresent())
				.map(profile -> new PeerHandMatchCandidatesResponse.Mentor(profile.id(), profile.fullName(),
						departmentOf(profile.id(), directory), offered(profile, active), profile.menteeCapacity(),
						mentoring.getOrDefault(profile.id(), 0L), !notAccepting.contains(profile.id())))
				.toList();
		return new PeerHandMatchCandidatesResponse(
				active.stream().sorted().toList(), students, mentors);
	}

	/** The mentor's times the two may meet in: free for the mentor, and clear of either student's other sessions. */
	@Transactional(readOnly = true)
	public List<MentorAvailabilitySlotResponse> slots(UUID actorId, UUID programId, UUID mentorId, UUID studentId) {
		Program program = programReportService.requireNamedReportReader(actorId, programId);
		Pair pair = requirePair(actorId, program, studentId, mentorId);
		return peerProposals.freeSlotsFor(pair.mentor(), pair.student()).stream()
				.map(slot -> new MentorAvailabilitySlotResponse(slot.getId(), slot.getStartsAt(),
						slot.getDurationMinutes(), false))
				.toList();
	}

	/**
	 * Makes the match and proposes its first session. Refused with a 400 when either person is not the program's (or
	 * they are the same person) or the category is off in the program; with a 409 when the two already have an open
	 * request or match, when the screen's warnings were not confirmed, or when the time was taken meanwhile.
	 */
	@Transactional
	public PeerHandMatchResponse match(UUID actorId, CreatePeerHandMatchRequest request) {
		Program program = programReportService.requireNamedReportReader(actorId, request.programId());
		AppUser coordinator = users.findById(actorId)
				.orElseThrow(() -> new ResourceNotFoundException("User not found: " + actorId));
		Pair pair = requirePair(actorId, program, request.studentId(), request.mentorId());
		Set<PeerTopicCategory> active = programPeerCategoryService.activeIn(program.getId());
		if (!active.contains(request.category())) {
			throw new InvalidRequestException(Texts.forRequest("error.peerCategoryInactive"));
		}
		// Both locked before the checks, so two coordinators (or a student) can't take the pair, the time, or the
		// student's time with another mentor twice.
		holds.lockPair(pair.mentor().getId(), pair.student().getId());
		boolean pairOpen = requests.findByRequesterIdOrderByCreatedAtDesc(pair.student().getId()).stream()
				.anyMatch(existing -> existing.getMentor().getId().equals(pair.mentor().getId())
						&& PeerTopicCategory.fromText(existing.getSupportArea()) != null
						&& LIVE.contains(existing.getStatus()));
		if (pairOpen) {
			throw new ConflictException(Texts.forRequest("error.handMatchPairOpen"));
		}
		boolean warned = needsConfirmation(pair.profile(), request.category(), active);
		if (warned && !request.override()) {
			throw new ConflictException(Texts.forRequest("error.handMatchNeedsOverride"));
		}
		MentorAvailabilitySlot slot = peerProposals.requireFreeSlot(pair.mentor(), pair.student(), request.slotId(),
				null);

		Organization team = personalTeamService.ensureFor(pair.student());
		String note = TextUtils.normalizeOptional(request.note());
		MentorshipRequest match = MentorshipRequest.fromRequest(new CreateMentorshipRequestSubmission(
				pair.student().getId(),
				team.getId(),
				pair.mentor().getId(),
				pair.student().getFullName(),
				request.category().name(),
				note == null ? DEFAULT_SUMMARY : note,
				MentorshipRequestUrgency.NOT_URGENT,
				MentorshipRequestFormat.SINGLE_MEETING,
				MeetingMode.ONLINE,
				null,
				null,
				null), pair.student(), team, pair.mentor());
		match.setStatus(MentorshipRequestStatus.ACCEPTED);
		match.setProgram(program);
		match.setMatchedBy(coordinator);
		MentorshipRequest saved = requests.saveAndFlush(match);
		if (warned) {
			log.info(
					"Peer hand match {} in program {} made by {} past the mentor's warnings (full, paused or category)",
					saved.getId(), program.getId(), coordinator.getId());
		}
		MeetingProposal proposal = peerProposals.open(saved, coordinator.getId(), slot.getStartsAt(),
				slot.getDurationMinutes(), false, false);

		tellMatched(pair.student(), "notification.peerHandMatch.menteeBody", pair.mentor(), request.category(),
				proposal, note);
		tellMatched(pair.mentor(), "notification.peerHandMatch.mentorBody", pair.student(), request.category(),
				proposal, note);
		return new PeerHandMatchResponse(saved.getId(), proposal.getId(), proposal.getScheduledAt());
	}

	/** Ends a peer match of a program the caller runs; anything else is not there (404) or not theirs (403). */
	@Transactional
	public void end(UUID actorId, UUID requestId, @Nullable String reason) {
		MentorshipRequest match = requests.findById(requestId)
				.filter(found -> PeerTopicCategory.fromText(found.getSupportArea()) != null
						&& found.getProgram() != null)
				.orElseThrow(() -> new ResourceNotFoundException("Peer mentoring not found: " + requestId));
		programReportService.requireNamedReportReader(actorId, Objects.requireNonNull(match.getProgram()).getId());
		AppUser coordinator = users.findById(actorId)
				.orElseThrow(() -> new ResourceNotFoundException("User not found: " + actorId));
		peerCancellations.endAsCoordinator(coordinator, requestId, reason);
	}

	private record Pair(AppUser student, AppUser mentor, MentorProfileResponse profile) {
	}

	/**
	 * The program's student and one of its peer mentors: two different people, neither the coordinator; a 400
	 * otherwise.
	 */
	private Pair requirePair(UUID actorId, Program program, UUID studentId, UUID mentorId) {
		if (studentId.equals(mentorId)) {
			throw new InvalidRequestException(Texts.forRequest("error.selfMentorshipRequest"));
		}
		if (actorId.equals(studentId) || actorId.equals(mentorId)) {
			throw new InvalidRequestException(Texts.forRequest("error.handMatchSelf"));
		}
		Map<UUID, InstitutionPerson> directory = directory(List.of(studentId, mentorId));
		AppUser student = users.findById(studentId)
				.filter(user -> program.getId().equals(user.getProgramId()) && user.has(UserRole.MENTEE)
						&& user.getStatus() == UserAccountStatus.APPROVED && isStudent(user, directory))
				.orElseThrow(
						() -> new InvalidRequestException(Texts.forRequest("error.handMatchStudentOutsideProgram")));
		Set<UUID> mentorIds = menteeProgramService.acceptedMentorIds(program.getId()).contains(mentorId)
				? Set.of(mentorId)
				: Set.of();
		MentorProfileResponse profile = mentorProfileService.findAmongExcept(mentorIds, studentId).stream()
				.findFirst()
				.orElseThrow(() -> new InvalidRequestException(Texts.forRequest("error.peerMentorOutsideProgram")));
		AppUser mentor = users.findById(mentorId)
				.filter(user -> isPeerMentor(user, directory))
				.orElseThrow(() -> new InvalidRequestException(Texts.forRequest("error.peerMentorOutsideProgram")));
		return new Pair(student, mentor, profile);
	}

	/** What the screen warns about: the mentor is full, takes no new requests, or does not list the category. */
	private boolean needsConfirmation(MentorProfileResponse profile, PeerTopicCategory category,
			Set<PeerTopicCategory> active) {
		boolean full = profile.menteeCapacity() != null
				&& activeMentees(List.of(profile.id())).getOrDefault(profile.id(), 0L) >= profile.menteeCapacity();
		boolean paused = !mentorProfileRepository.findIdsNotAcceptingRequests(List.of(profile.id())).isEmpty();
		return full || paused || !offered(profile, active).contains(category);
	}

	private void tellMatched(AppUser reader, String bodyKey, AppUser other, PeerTopicCategory category,
			MeetingProposal proposal, @Nullable String note) {
		// An erased account keeps its requests; it gets no notice and no mail at its placeholder address.
		if (reader.getStatus() != UserAccountStatus.APPROVED) {
			return;
		}
		String title = Texts.get(reader, "notification.peerHandMatch.title");
		String body = Texts.get(reader, bodyKey, other.getFullName(),
				Texts.get(reader, "peerTopic." + category.name()),
				MeetingSlotTimes.formatForPeople(proposal.getScheduledAt(), reader.getPreferredLanguage()));
		String withNote = note == null ? body : body + " " + Texts.get(reader, "notification.peerHandMatch.note", note);
		notifications.create(reader, NotificationCategory.MEETING_CHANGE, title,
				TextUtils.clip(withNote, NOTIFICATION_BODY_MAX), PeerMeetingProposalService.APPOINTMENTS);
		mail.sendOptionalAfterCommit(reader, NotificationCategory.MEETING_CHANGE, title,
				Texts.get(reader, "mail.peerHandMatch.body",
						reader.getFullName(), withNote, mail.link(PeerMeetingProposalService.APPOINTMENTS)));
	}

	/**
	 * How many students each mentor mentors now: their accepted requests, since accepting a peer request makes no
	 * mentorship (so {@link MentorProfileResponse#activeMenteeCount} stays 0 for a peer mentor) and a pair has one
	 * open match at most.
	 */
	private Map<UUID, Long> activeMentees(Collection<UUID> mentorIds) {
		if (mentorIds.isEmpty()) {
			return Map.of();
		}
		return requests.countByMentorIdInAndStatusIn(mentorIds, EnumSet.of(MentorshipRequestStatus.ACCEPTED))
				.stream()
				.collect(Collectors.toMap(MentorCount::getMentorId, MentorCount::getTotal));
	}

	/** The program's active categories the mentor lists, in the board's order. */
	private static List<PeerTopicCategory> offered(MentorProfileResponse profile, Set<PeerTopicCategory> active) {
		return (profile.specialties() == null ? List.<String>of() : profile.specialties()).stream()
				.map(PeerTopicCategory::fromText)
				.filter(Objects::nonNull)
				.filter(active::contains)
				.distinct()
				.sorted()
				.toList();
	}

	private static boolean isStudent(AppUser user, Map<UUID, InstitutionPerson> directory) {
		return Optional.ofNullable(directory.get(user.getId()))
				.map(person -> person.kinds().contains(IdentityKind.STUDENT))
				.orElse(false);
	}

	/** As in the student workspace: a student who holds MENTOR now (a revoked badge takes it away). */
	private static boolean isPeerMentor(AppUser user, Map<UUID, InstitutionPerson> directory) {
		return user.has(UserRole.MENTOR) && user.getStatus() == UserAccountStatus.APPROVED
				&& isStudent(user, directory);
	}

	private static @Nullable String departmentOf(UUID userId, Map<UUID, InstitutionPerson> directory) {
		InstitutionPerson person = directory.get(userId);
		return person == null ? null : person.getDepartmentName();
	}

	/** Each person's latest directory record, in one query. */
	private Map<UUID, InstitutionPerson> directory(Collection<UUID> userIds) {
		Map<UUID, InstitutionPerson> latest = new HashMap<>();
		if (userIds.isEmpty()) {
			return latest;
		}
		for (InstitutionPerson person : people.findByUserIdIn(new ArrayList<>(userIds))) {
			if (person.getUser() != null) {
				latest.merge(person.getUser().getId(), person, InstitutionPerson::newer);
			}
		}
		return latest;
	}
}
