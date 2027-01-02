package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.IdentityKind;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.PeerTopicLevel;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateMentorshipRequestSubmission;
import com.dps.teknokent.dto.requests.CreatePeerMentoringRequest;
import com.dps.teknokent.dto.requests.PeerExperienceCardRequest;
import com.dps.teknokent.dto.requests.SavePeerMentorProfileRequest;
import com.dps.teknokent.dto.responses.MentorAvailabilitySlotResponse;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.dto.responses.MentorshipRequestResponse;
import com.dps.teknokent.dto.responses.PeerCategoryCountResponse;
import com.dps.teknokent.dto.responses.PeerExperienceCardResponse;
import com.dps.teknokent.dto.responses.PeerMentorCardResponse;
import com.dps.teknokent.dto.responses.PeerMentorDetailResponse;
import com.dps.teknokent.dto.responses.PeerMentorMatchResponse;
import com.dps.teknokent.dto.responses.PeerMentorProfileResponse;
import com.dps.teknokent.dto.responses.PeerMentoringRequestResponse;
import com.dps.teknokent.dto.responses.PeerRequestWindowResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.InstitutionPerson;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorExperience;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.InstitutionPersonRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorCount;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.PeerMentorDraftRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.ProposedSlots;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * Peer mentoring for ODTÜ students: the peer mentors of the student's own program (never Teknokent mentors), and
 * requests to them. A request goes through the ordinary mentorship-request flow, filed under the student's team; a
 * student without one gets their hidden personal team at that moment.
 */
@Service
@RequiredArgsConstructor
public class PeerMentoringService {

	static final Set<MentorshipRequestStatus> OPEN = EnumSet.of(MentorshipRequestStatus.PENDING,
			MentorshipRequestStatus.MORE_INFO_REQUESTED, MentorshipRequestStatus.COUNTER_PROPOSED);
	private static final Locale TR = Locale.forLanguageTag("tr");
	/** "Bu hafta müsait": a free slot within the next seven days. */
	static final Duration THIS_WEEK = Duration.ofDays(7);
	/** How many mentors "Bana uygun mentoru bul" offers. */
	static final int MATCH_LIMIT = 5;
	private static final Pattern WEB_LINK = Pattern.compile("^https?://\\S+$", Pattern.CASE_INSENSITIVE);

	private final DomainLookupService domainLookupService;
	private final InstitutionDirectoryService institutionDirectoryService;
	private final InstitutionPersonRepository institutionPersonRepository;
	private final MenteeProgramService menteeProgramService;
	private final MentorProfileService mentorProfileService;
	private final MentorshipRequestService mentorshipRequestService;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final PersonalTeamService personalTeamService;
	private final MentorProfileRepository mentorProfileRepository;
	private final AppUserRepository appUserRepository;
	private final BadgeService badgeService;
	private final ProgramPeerCategoryService programPeerCategoryService;
	private final ProgramMentorRepository programMentorRepository;
	private final ProgramRepository programRepository;
	private final MentorAvailabilitySlotRepository mentorAvailabilitySlotRepository;
	private final PeerMentorDraftRepository peerMentorDraftRepository;
	private final MentorSlotHolds mentorSlotHolds;

	/**
	 * The peer mentors of the student's program, the student left out; empty for a student in no program. A
	 * sub-topic keeps the mentors who offer it; {@code availableThisWeek} keeps those with a free slot in {@link
	 * #THIS_WEEK}.
	 */
	@Transactional(readOnly = true)
	public List<PeerMentorCardResponse> mentors(UUID actorId, PeerTopicCategory category, String query,
			String subTopic, boolean availableThisWeek) {
		AppUser student = requireStudent(actorId);
		Set<PeerTopicCategory> active = activeForStudent(student);
		if (category != null && !active.contains(category)) {
			return List.of();
		}
		String department = departmentOf(student.getId(), null);
		String needle = query == null || query.isBlank() ? null : query.trim().toLowerCase(TR);
		String wantedSubTopic = TextUtils.normalizeOptional(subTopic);
		List<MentorProfileResponse> mentors = peerMentorsFor(student, null).stream()
				.filter(profile -> wantedSubTopic == null || offers(profile, wantedSubTopic))
				.toList();
		Set<UUID> free = freeThisWeek(mentors);
		Set<UUID> paused = notAccepting(mentors);
		Map<UUID, String> places = placesOf(mentors.stream().map(MentorProfileResponse::id).toList());
		return mentors.stream()
				.map(profile -> toCard(profile, department, active, free.contains(profile.id()),
						!paused.contains(profile.id()), places.get(profile.id())))
				.filter(card -> !card.categories().isEmpty())
				.filter(card -> category == null || card.categories().contains(category))
				.filter(card -> !availableThisWeek || card.availableThisWeek())
				.filter(card -> needle == null || matches(card, needle))
				.toList();
	}

	/**
	 * "Bana uygun mentoru bul": the mentors of the student's program who offer this topic and whom the student could
	 * ask now, best first. Nothing is stored, and a mentor who does not offer the topic never fills up a short list.
	 */
	@Transactional(readOnly = true)
	public PeerMentorMatchResponse match(UUID actorId, PeerTopicCategory category, Collection<String> subTopics,
			boolean thisWeek) {
		AppUser student = requireStudent(actorId);
		Set<PeerTopicCategory> active = activeForStudent(student);
		List<MentorProfileResponse> askable = askableBy(student);
		List<Candidate> ranked = rank(candidates(student, askable, active, category, subTopics), thisWeek);
		Map<PeerTopicCategory, Integer> counts = countByCategory(askable, active);
		return new PeerMentorMatchResponse(ranked.size(),
				ranked.stream().limit(MATCH_LIMIT).map(Candidate::match).toList(),
				counts.entrySet().stream()
						.filter(entry -> entry.getKey() != category)
						.map(entry -> new PeerCategoryCountResponse(entry.getKey(), entry.getValue()))
						.toList());
	}

	/**
	 * The mentors a request from this student would go through to now: taking requests, with a place left, and
	 * neither asked already nor mentoring the student.
	 */
	private List<MentorProfileResponse> askableBy(AppUser student) {
		List<MentorProfileResponse> mentors = peerMentorsFor(student, null);
		Set<UUID> paused = notAccepting(mentors);
		Set<UUID> asked = mentorshipRequestRepository.findByRequesterIdOrderByCreatedAtDesc(student.getId()).stream()
				.filter(request -> request.getStatus().isOpen()
						|| request.getStatus() == MentorshipRequestStatus.ACCEPTED)
				.map(request -> request.getMentor().getId())
				.collect(Collectors.toSet());
		return mentors.stream()
				.filter(profile -> !isFull(profile) && !paused.contains(profile.id()) && !asked.contains(profile.id()))
				.toList();
	}

	private List<Candidate> candidates(AppUser student, List<MentorProfileResponse> askable,
			Set<PeerTopicCategory> active, PeerTopicCategory category, Collection<String> subTopics) {
		List<MentorProfileResponse> offering = askable.stream()
				.filter(profile -> offeredCategories(profile.specialties(), active).contains(category))
				.toList();
		if (offering.isEmpty()) {
			return List.of();
		}
		List<UUID> ids = offering.stream().map(MentorProfileResponse::id).toList();
		List<String> wanted = cleaned(subTopics);
		String department = departmentOf(student.getId(), null);
		Set<UUID> free = freeThisWeek(offering);
		Map<UUID, PeerTopicLevel> levels = new HashMap<>();
		Map<UUID, String> places = new HashMap<>();
		mentorProfileRepository.findAllById(ids).forEach(profile -> {
			PeerTopicLevel level = profile.getCategoryLevels().get(category);
			if (level != null) {
				levels.put(profile.getId(), level);
			}
			String place = TextUtils.normalizeOptional(profile.getMeetingPlace());
			if (place != null) {
				places.put(profile.getId(), place);
			}
		});
		Map<UUID, Long> waiting = mentorshipRequestRepository.countByMentorIdInAndStatusIn(ids, OPEN).stream()
				.collect(Collectors.toMap(MentorCount::getMentorId, MentorCount::getTotal));
		return offering.stream()
				.map(profile -> {
					PeerMentorCardResponse card = toCard(profile, department, active, free.contains(profile.id()),
							true, places.get(profile.id()));
					return new Candidate(
							new PeerMentorMatchResponse.Match(card,
									wanted.stream().filter(subTopic -> offers(profile, subTopic)).toList(),
									levels.get(profile.id())),
							sameDepartment(card.department(), department),
							profile.activeMenteeCount() + waiting.getOrDefault(profile.id(), 0L));
				})
				.toList();
	}

	/**
	 * Most asked sub-topics first; then, when the student is in a hurry, a free hour this week; then the mentor's own
	 * level in the topic, the same department, and whoever has the fewest mentees and waiting requests, so requests
	 * spread. The id makes the order total: the same answers always give the same list.
	 */
	private static List<Candidate> rank(List<Candidate> candidates, boolean thisWeek) {
		return candidates.stream()
				.sorted(Comparator.<Candidate>comparingInt(candidate -> -candidate.match().subTopics().size())
						.thenComparing(candidate -> !(thisWeek && candidate.card().availableThisWeek()))
						.thenComparing(candidate -> candidate.match().level(),
								Comparator.nullsLast(Comparator.reverseOrder()))
						.thenComparing(candidate -> !candidate.sameDepartment())
						.thenComparingLong(Candidate::load)
						.thenComparing(candidate -> candidate.card().mentorId()))
				.toList();
	}

	/** A mentor being ranked; the load (mentees and waiting requests) orders the list but is never shown. */
	private record Candidate(PeerMentorMatchResponse.Match match, boolean sameDepartment, long load) {

		PeerMentorCardResponse card() {
			return match.mentor();
		}
	}

	/**
	 * One peer mentor's profile page, for a student of the same program: the same mentors the directory lists, so a
	 * mentor outside the program, the student themselves, or one with no active category is not found.
	 */
	@Transactional(readOnly = true)
	public PeerMentorDetailResponse mentor(UUID actorId, UUID mentorId) {
		AppUser student = requireStudent(actorId);
		Set<PeerTopicCategory> active = activeForStudent(student);
		MentorProfileResponse profile = peerMentorsFor(student, mentorId).stream()
				.findFirst()
				.orElseThrow(() -> mentorNotFound(mentorId));
		PeerMentorCardResponse card = toCard(profile, departmentOf(student.getId(), null), active,
				!freeThisWeek(List.of(profile)).isEmpty(), notAccepting(List.of(profile)).isEmpty(),
				mentorProfileService.meetingPlaceOf(mentorId));
		if (card.categories().isEmpty()) {
			throw mentorNotFound(mentorId);
		}
		MentorProfile published = mentorProfileRepository.findById(mentorId)
				.orElseThrow(() -> mentorNotFound(mentorId));
		return PeerMentorDetailResponse.of(card, profile,
				webLinkOrNull(domainLookupService.requireUser(mentorId).getLinkedinUrl()),
				mentorProfileService.findAvailabilityRules(mentorId), levelsFor(published, card.categories()),
				cardsOf(published));
	}

	/** For each category active in the student's program, how many of its peer mentors offer it. */
	@Transactional(readOnly = true)
	public List<PeerCategoryCountResponse> mentorCounts(UUID actorId) {
		AppUser student = requireStudent(actorId);
		Set<PeerTopicCategory> active = activeForStudent(student);
		Map<PeerTopicCategory, Integer> counts = countByCategory(peerMentorsFor(student, null), active);
		return active.stream()
				.sorted()
				.map(category -> new PeerCategoryCountResponse(category, counts.getOrDefault(category, 0)))
				.toList();
	}

	/** In the board's order; a category nobody offers is left out. */
	private static Map<PeerTopicCategory, Integer> countByCategory(List<MentorProfileResponse> mentors,
			Set<PeerTopicCategory> active) {
		return mentors.stream()
				.flatMap(profile -> offeredCategories(profile.specialties(), active).stream())
				.collect(Collectors.groupingBy(Function.identity(), () -> new EnumMap<>(PeerTopicCategory.class),
						Collectors.summingInt(category -> 1)));
	}

	/**
	 * The categories the caller may use: as {@code MENTEE}, the ones active in the student's program; as
	 * {@code MENTOR}, the ones active in any program the student mentors in. Empty outside every program.
	 */
	@Transactional(readOnly = true)
	public List<PeerTopicCategory> categories(UUID actorId, UserRole side) {
		Set<PeerTopicCategory> active = side == UserRole.MENTOR
				? activeForMentor(requirePeerMentor(actorId))
				: activeForStudent(requireStudent(actorId));
		return active.stream().sorted().toList();
	}

	/** Whether the student's program takes requests now; a student in no program has none that is closed. */
	@Transactional(readOnly = true)
	public PeerRequestWindowResponse requestWindow(UUID actorId) {
		return new PeerRequestWindowResponse(menteeProgramService.programOf(requireStudent(actorId))
				.flatMap(programRepository::findById)
				.map(Program::takesPeerRequests)
				.orElse(true));
	}

	/** The student's own requests ({@code MENTEE}), or the ones a peer mentor received ({@code MENTOR}). */
	@Transactional(readOnly = true)
	public List<PeerMentoringRequestResponse> requests(UUID actorId, UserRole side) {
		List<MentorshipRequest> requests;
		if (side == UserRole.MENTOR) {
			AppUser mentor = requirePeerMentor(actorId);
			requests = mentorshipRequestRepository.findByMentorIdOrderByCreatedAtDesc(mentor.getId());
		} else {
			AppUser student = requireStudent(actorId);
			requests = mentorshipRequestRepository.findByRequesterIdOrderByCreatedAtDesc(student.getId());
		}
		return requests.stream()
				.filter(request -> PeerTopicCategory.fromText(request.getSupportArea()) != null)
				.map(this::toResponse)
				.toList();
	}

	/** A student whose request to this peer mentor is waiting or accepted; anyone else is not found. */
	PeerMentoringRequestResponse.Person requireMentee(UUID mentorId, UUID menteeId) {
		AppUser mentor = requirePeerMentor(mentorId);
		return mentorshipRequestRepository.findByMentorIdOrderByCreatedAtDesc(mentor.getId()).stream()
				.filter(request -> request.getRequester().getId().equals(menteeId))
				.filter(request -> PeerTopicCategory.fromText(request.getSupportArea()) != null)
				.filter(request -> request.getStatus().isOpen()
						|| request.getStatus() == MentorshipRequestStatus.ACCEPTED)
				.findFirst()
				.map(request -> toResponse(request).mentee())
				.orElseThrow(() -> new ResourceNotFoundException("Mentee not found: " + menteeId));
	}

	@Transactional
	public PeerMentoringRequestResponse create(UUID actorId, CreatePeerMentoringRequest request) {
		AppUser student = requireStudent(actorId);
		if (!activeForStudent(student).contains(request.category())) {
			throw new InvalidRequestException(Texts.forRequest("error.peerCategoryInactive"));
		}
		if (student.getId().equals(request.mentorId())) {
			throw new InvalidRequestException(Texts.forRequest("error.selfMentorshipRequest"));
		}
		MentorProfileResponse mentorProfile = peerMentorsFor(student, request.mentorId()).stream()
				.findFirst()
				.orElseThrow(() -> new InvalidRequestException(Texts.forRequest("error.peerMentorOutsideProgram")));
		if (!offeredCategories(mentorProfile.specialties(), activeForStudent(student)).contains(request.category())) {
			throw new InvalidRequestException(Texts.forRequest("error.peerMentorCategoryNotOffered"));
		}
		if (!notAccepting(List.of(mentorProfile)).isEmpty()) {
			throw new ConflictException(Texts.forRequest("error.peerMentorNotAccepting"));
		}
		// Face to face only where the mentor named a place; online is always on offer.
		@Nullable
		String place = request.format() == PeerMeetingFormat.IN_PERSON
				? mentorProfileService.meetingPlaceOf(request.mentorId())
				: null;
		if (request.format() == PeerMeetingFormat.IN_PERSON && place == null) {
			throw new InvalidRequestException(Texts.forRequest("error.peerInPersonUnavailable"));
		}
		// Locked before the checks, so a double send can't open two requests or take one time twice.
		mentorSlotHolds.lock(request.mentorId());
		boolean alreadyOpen = mentorshipRequestRepository.findByRequesterIdOrderByCreatedAtDesc(student.getId())
				.stream()
				.anyMatch(existing -> existing.getMentor().getId().equals(request.mentorId())
						&& OPEN.contains(existing.getStatus()));
		if (alreadyOpen) {
			throw new ConflictException(Texts.forRequest("error.peerRequestOpen"));
		}
		if (mentorProfileService.isFull(request.mentorId())) {
			throw new ConflictException(Texts.forRequest("error.peerMentorFull"));
		}
		Instant startsAt = requireFreeSlot(request.mentorId(), request.slotId());
		Organization team = personalTeamService.ensureFor(student);
		MentorshipRequestResponse created = mentorshipRequestService.create(new CreateMentorshipRequestSubmission(
				student.getId(),
				team.getId(),
				request.mentorId(),
				student.getFullName(),
				request.category().name(),
				request.message().trim(),
				MentorshipRequestUrgency.NOT_URGENT,
				MentorshipRequestFormat.SINGLE_MEETING,
				request.format() == null ? MeetingMode.NO_PREFERENCE : request.format().mode(),
				ProposedSlots.PREFERRED_LINE_PREFIX + MeetingSlotTimes.formatMachineSlot(startsAt),
				null,
				null));
		MentorshipRequest saved = mentorshipRequestRepository.findById(created.id())
				.orElseThrow(() -> new ResourceNotFoundException("Mentorship request not found: " + created.id()));
		saved.setMeetingPlace(place);
		return toResponse(saved);
	}

	/**
	 * The times a student may pick for a first meeting with one of their program's peer mentors: 404 for anyone else,
	 * so the endpoint does not tell which ids are mentors elsewhere.
	 */
	@Transactional(readOnly = true)
	public List<MentorAvailabilitySlotResponse> slots(UUID actorId, UUID mentorId) {
		AppUser student = requireStudent(actorId);
		if (student.getId().equals(mentorId) || peerMentorsFor(student, mentorId).isEmpty()) {
			throw new ResourceNotFoundException("Peer mentor not found: " + mentorId);
		}
		return mentorSlotHolds.freeSlots(mentorId).stream()
				.map(slot -> new MentorAvailabilitySlotResponse(slot.getId(), slot.getStartsAt(),
						slot.getDurationMinutes(), false))
				.toList();
	}

	/** The start of the mentor's slot the student picked, once it is known to be theirs to take (mentor locked). */
	private Instant requireFreeSlot(UUID mentorId, UUID slotId) {
		MentorAvailabilitySlot slot = mentorAvailabilitySlotRepository.findById(slotId)
				.filter(found -> found.getMentor().getId().equals(mentorId))
				.orElseThrow(() -> new ConflictException(Texts.forRequest("error.peerSlotUnavailable")));
		if (slot.getStartsAt().isBefore(MeetingSlotTimes.earliestBookable())) {
			throw new InvalidRequestException(Texts.forRequest("error.slotTooSoon"));
		}
		if (mentorSlotHolds.isTaken(mentorId, slot.getStartsAt())) {
			throw new ConflictException(Texts.forRequest("error.peerSlotUnavailable"));
		}
		return slot.getStartsAt();
	}

	/** The peer mentor's own profile; 404 until they publish one with the wizard. */
	@Transactional(readOnly = true)
	public PeerMentorProfileResponse profile(UUID actorId) {
		AppUser mentor = requirePeerMentor(actorId);
		return toProfileResponse(mentor, requireProfile(mentor));
	}

	/**
	 * Publishes or updates the wizard's answers. No approval step (board: "ek onay adımı yok"): the badge already made
	 * the student one of their program's mentors, so the profile shows in the program's directory at once.
	 */
	@Transactional
	public PeerMentorProfileResponse saveProfile(UUID actorId, SavePeerMentorProfileRequest request) {
		AppUser mentor = requirePeerMentor(actorId);
		if (!activeForMentor(mentor).containsAll(request.categories())) {
			throw new InvalidRequestException(Texts.forRequest("error.peerCategoryInactive"));
		}
		MentorProfile profile = mentorProfileRepository.findById(mentor.getId())
				.orElseGet(() -> MentorProfile.blankFor(mentor, mentorProfileRepository.findMaxSortOrder() + 1));
		Optional<InstitutionPerson> person = institutionPersonRepository.findFirstByUserIdOrderBySyncedAtDesc(
				mentor.getId());
		List<PeerTopicCategory> chosen = request.categories().stream().distinct().toList();
		List<MentorExperience> cards = request.experiences() == null ? null
				: request.experiences().stream().map(PeerMentoringService::experienceCard).toList();
		profile.setSpecialties(new ArrayList<>(chosen.stream().map(Enum::name).toList()));
		if (request.levels() != null) {
			profile.getCategoryLevels().clear();
			request.levels().forEach((category, level) -> {
				if (level != null) {
					profile.getCategoryLevels().put(category, level);
				}
			});
		}
		// A level outlives neither its category nor a payload that leaves levels out.
		profile.getCategoryLevels().keySet().retainAll(chosen);
		if (cards != null) {
			profile.getExperiences().clear();
			profile.getExperiences().addAll(cards);
		}
		profile.setOfferings(new ArrayList<>(cleaned(request.subTopics())));
		profile.setStrongCourses(new ArrayList<>(cleaned(request.strongCourses())));
		profile.setProjects(new ArrayList<>(cleaned(request.projects())));
		profile.setErasmus(TextUtils.normalizeOptional(request.erasmus()));
		profile.setAbout(request.helpWith().trim());
		person.map(InstitutionPerson::getDepartmentName).ifPresent(profile::setDepartment);
		person.map(InstitutionPerson::getClassYear).map(String::valueOf).ifPresent(profile::setStudyYear);
		if (request.meetingPlace() != null) {
			profile.setMeetingPlace(TextUtils.normalizeOptional(request.meetingPlace()));
		}
		mentor.setLinkedinUrl(TextUtils.normalizeOptional(request.linkedinUrl()));
		appUserRepository.save(mentor);
		peerMentorDraftRepository.deleteByUserId(mentor.getId());
		return toProfileResponse(mentor, mentorProfileRepository.save(profile));
	}

	/** "Kapasitem" on Mentor profilim: saved at once, apart from the wizard's answers and the weekly hours. */
	@Transactional
	public PeerMentorProfileResponse saveIntake(UUID actorId, @Nullable Integer menteeCapacity,
			boolean acceptingRequests) {
		AppUser mentor = requirePeerMentor(actorId);
		MentorProfile profile = requireProfile(mentor);
		if (menteeCapacity != null) {
			profile.setMenteeCapacity(menteeCapacity);
		}
		profile.setAcceptingRequests(acceptingRequests);
		return toProfileResponse(mentor, mentorProfileRepository.save(profile));
	}

	private MentorProfile requireProfile(AppUser mentor) {
		return mentorProfileRepository.findById(mentor.getId())
				.orElseThrow(() -> new ResourceNotFoundException("No peer-mentor profile yet: " + mentor.getId()));
	}

	private PeerMentorProfileResponse toProfileResponse(AppUser mentor, MentorProfile profile) {
		Optional<InstitutionPerson> person = institutionPersonRepository.findFirstByUserIdOrderBySyncedAtDesc(
				mentor.getId());
		List<PeerTopicCategory> offered = offeredCategories(profile.getSpecialties(), activeForMentor(mentor));
		return new PeerMentorProfileResponse(
				offered,
				List.copyOf(profile.getOfferings()),
				List.copyOf(profile.getStrongCourses()),
				List.copyOf(profile.getProjects()),
				profile.getErasmus(),
				profile.getAbout(),
				mentor.getLinkedinUrl(),
				person.map(InstitutionPerson::getDepartmentName).orElse(profile.getDepartment()),
				person.map(InstitutionPerson::getClassYear).orElseGet(() -> parseYear(profile.getStudyYear())),
				profile.getMenteeCapacity(),
				profile.isAcceptingRequests(),
				levelsFor(profile, offered),
				cardsOf(profile),
				TextUtils.normalizeOptional(profile.getMeetingPlace()));
	}

	/** Months are whole: a card stores the first day of its start and end months. */
	private static MentorExperience experienceCard(PeerExperienceCardRequest card) {
		if (card.endedOn() != null && card.endedOn().isBefore(card.startedOn())) {
			throw new InvalidRequestException(Texts.forRequest("error.peerExperienceMonths"));
		}
		return new MentorExperience(card.title().trim(), TextUtils.normalizeOptional(card.organization()), null,
				TextUtils.normalizeOptional(card.summary()), card.kind(), card.startedOn().atDay(1),
				card.endedOn() == null ? null : card.endedOn().atDay(1));
	}

	private static Map<PeerTopicCategory, PeerTopicLevel> levelsFor(MentorProfile profile,
			Collection<PeerTopicCategory> shown) {
		Map<PeerTopicCategory, PeerTopicLevel> levels = new EnumMap<>(PeerTopicCategory.class);
		profile.getCategoryLevels().forEach((category, level) -> {
			if (shown.contains(category)) {
				levels.put(category, level);
			}
		});
		return levels;
	}

	private static List<PeerExperienceCardResponse> cardsOf(MentorProfile profile) {
		return profile.getExperiences().stream().map(PeerExperienceCardResponse::of).toList();
	}

	private static List<String> cleaned(Collection<String> values) {
		return values == null ? List.of()
				: values.stream().map(String::trim).filter(value -> !value.isEmpty())
						.distinct().toList();
	}

	/**
	 * The peer mentors of the student's program, the student left out; with {@code onlyMentorId}, at most that one, so
	 * a
	 * single profile counts mentees and meetings for that mentor alone.
	 */
	private List<MentorProfileResponse> peerMentorsFor(AppUser student, @Nullable UUID onlyMentorId) {
		Optional<UUID> program = menteeProgramService.programOf(student);
		if (program.isEmpty()) {
			return List.of();
		}
		Set<UUID> accepted = menteeProgramService.acceptedMentorIds(program.get());
		Set<UUID> wanted = onlyMentorId == null ? accepted
				: accepted.contains(onlyMentorId) ? Set.of(onlyMentorId) : Set.of();
		if (wanted.isEmpty()) {
			return List.of();
		}
		return mentorProfileService.findAmongExcept(wanted, student.getId()).stream()
				.filter(profile -> isPeerMentor(domainLookupService.requireUser(profile.id())))
				.toList();
	}

	/** Compared the way the text search is, with Turkish case rules ("İ" and "ı"). */
	private static boolean offers(MentorProfileResponse profile, String subTopic) {
		String wanted = subTopic.toLowerCase(TR);
		return profile.offerings() != null
				&& profile.offerings().stream().anyMatch(offered -> offered.trim().toLowerCase(TR).equals(wanted));
	}

	/**
	 * The mentors among these with a free slot in the next {@link #THIS_WEEK} that can still be booked, i.e. no sooner
	 * than the booking lead, and that no open request holds: the times the request dialog would offer.
	 */
	private Set<UUID> freeThisWeek(Collection<MentorProfileResponse> mentors) {
		if (mentors.isEmpty()) {
			return Set.of();
		}
		Instant now = Instant.now();
		return mentorSlotHolds.withFreeSlotBetween(mentors.stream().map(MentorProfileResponse::id).toList(),
				now.plus(MeetingSlotTimes.MIN_BOOKING_LEAD), now.plus(THIS_WEEK));
	}

	private Set<UUID> notAccepting(Collection<MentorProfileResponse> mentors) {
		return mentors.isEmpty() ? Set.of()
				: mentorProfileRepository.findIdsNotAcceptingRequests(
						mentors.stream().map(MentorProfileResponse::id).toList());
	}

	/**
	 * Only the peer wizard checks that the LinkedIn address is a web link; sign-up and the profile form do not, so
	 * anything else is held back rather than handed to another student's browser.
	 */
	private static @Nullable String webLinkOrNull(@Nullable String url) {
		return url != null && WEB_LINK.matcher(url.trim()).matches() ? url.trim() : null;
	}

	private static ResourceNotFoundException mentorNotFound(UUID mentorId) {
		return new ResourceNotFoundException("Peer mentor not found: " + mentorId);
	}

	/** Package-private for the student workspace's other services, so they share one notion of an ODTÜ student. */
	AppUser requireStudent(UUID actorId) {
		AppUser user = domainLookupService.requireUser(actorId);
		if (!user.has(UserRole.MENTEE) || !isStudent(user)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN,
					Texts.forRequest("error.peerMentoringStudentsOnly"));
		}
		return user;
	}

	/**
	 * The mentor side (received requests, profile) is open to a student who holds MENTOR now. D4 seam: a revoked
	 * Akran Mentoru badge takes MENTOR away (BadgeService), so a student whose badge was revoked can no longer act on
	 * requests or mentorships they already have; what should happen to those is the parked decision D4, and this is
	 * the one check to change when it is made.
	 */
	AppUser requirePeerMentor(UUID actorId) {
		AppUser user = domainLookupService.requireUser(actorId);
		if (!isPeerMentor(user)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN,
					Texts.forRequest("error.peerMentoringStudentsOnly"));
		}
		return user;
	}

	private boolean isPeerMentor(AppUser user) {
		return user.has(UserRole.MENTOR) && isStudent(user);
	}

	private boolean isStudent(AppUser user) {
		return institutionDirectoryService.kindsOf(user.getId()).contains(IdentityKind.STUDENT);
	}

	/** The categories open in a student's program, read for their advisor or mentor: no check on who asks. */
	Set<PeerTopicCategory> activeForStudent(UUID studentId) {
		return activeForStudent(domainLookupService.requireUser(studentId));
	}

	private Set<PeerTopicCategory> activeForStudent(AppUser student) {
		return menteeProgramService.programOf(student)
				.map(programPeerCategoryService::activeIn)
				.orElseGet(() -> EnumSet.noneOf(PeerTopicCategory.class));
	}

	/** Over the running programs the student mentors in; an archived program's categories no longer count. */
	private Set<PeerTopicCategory> activeForMentor(AppUser mentor) {
		List<UUID> programIds = programMentorRepository
				.findByMentorIdAndStatusOrderByCreatedAtDesc(mentor.getId(), ProgramMentorStatus.ACCEPTED).stream()
				.map(ProgramMentor::getProgramId)
				.toList();
		return programPeerCategoryService.activeIn(programRepository.findAllById(programIds).stream()
				.filter(program -> program.getStatus() == ProgramStatus.ACTIVE)
				.map(Program::getId)
				.toList());
	}

	/**
	 * The categories a mentor's stored topics name that are active now. A category the coordinator turned off
	 * drops out here, so the wizard does not offer it back and the directory does not show it.
	 */
	private static List<PeerTopicCategory> offeredCategories(List<String> specialties, Set<PeerTopicCategory> active) {
		return (specialties == null ? List.<String>of() : specialties).stream()
				.map(PeerTopicCategory::fromText)
				.filter(Objects::nonNull)
				.filter(active::contains)
				.distinct()
				.toList();
	}

	/** Only the categories active in the student's program show on the card. */
	private PeerMentorCardResponse toCard(MentorProfileResponse profile, @Nullable String studentDepartment,
			Set<PeerTopicCategory> active, boolean availableThisWeek, boolean acceptingRequests,
			@Nullable String meetingPlace) {
		Optional<InstitutionPerson> person = institutionPersonRepository
				.findFirstByUserIdOrderBySyncedAtDesc(profile.id());
		String fallbackDepartment = profile.studentProfile() == null ? null : profile.studentProfile().department();
		String department = person.map(InstitutionPerson::getDepartmentName).orElse(fallbackDepartment);
		Integer classYear = person.map(InstitutionPerson::getClassYear)
				.orElseGet(() -> parseYear(
						profile.studentProfile() == null ? null : profile.studentProfile().studyYear()));
		List<PeerTopicCategory> categories = offeredCategories(profile.specialties(), active);
		String helpWith = profile.about() != null && !profile.about().isBlank()
				? profile.about()
				: String.join(", ", profile.offerings() == null ? List.of() : profile.offerings());
		List<String> reasons = sameDepartment(department, studentDepartment)
				? List.of(Texts.forRequest("peer.reason.sameDepartment"))
				: List.of();
		return new PeerMentorCardResponse(profile.id(), profile.fullName(), department, classYear, categories,
				profile.offerings() == null ? List.of() : List.copyOf(profile.offerings()), helpWith,
				reasons, isFull(profile), acceptingRequests, badgeService.publicOf(profile.id()), availableThisWeek,
				meetingPlace);
	}

	/** Each listed mentor's face-to-face place, in one query; a mentor who meets online only has none. */
	private Map<UUID, String> placesOf(Collection<UUID> mentorIds) {
		Map<UUID, String> places = new HashMap<>();
		if (mentorIds.isEmpty()) {
			return places;
		}
		mentorProfileRepository.findAllById(mentorIds).forEach(profile -> {
			String place = TextUtils.normalizeOptional(profile.getMeetingPlace());
			if (place != null) {
				places.put(profile.getId(), place);
			}
		});
		return places;
	}

	private static boolean sameDepartment(@Nullable String department, @Nullable String studentDepartment) {
		return department != null && department.equalsIgnoreCase(studentDepartment);
	}

	private static boolean isFull(MentorProfileResponse profile) {
		return profile.menteeCapacity() != null && profile.activeMenteeCount() >= profile.menteeCapacity();
	}

	PeerMentoringRequestResponse toResponse(MentorshipRequest request) {
		AppUser mentor = request.getMentor();
		AppUser mentee = request.getRequester();
		return new PeerMentoringRequestResponse(
				request.getId(),
				new PeerMentoringRequestResponse.Person(mentor.getId(), mentor.getFullName(),
						departmentOf(mentor.getId(), null)),
				new PeerMentoringRequestResponse.Person(mentee.getId(), mentee.getFullName(),
						departmentOf(mentee.getId(), null)),
				PeerTopicCategory.fromText(request.getSupportArea()),
				request.getSummary(),
				request.getStatus(),
				request.getCreatedAt(),
				request.getAcceptedAt(),
				ProposedSlots.preferred(request.getRequesterMessage()).stream()
						.map(MeetingSlotTimes::parseMachineSlot)
						.filter(Objects::nonNull)
						.findFirst()
						.orElse(null),
				PeerMeetingFormat.of(request.getMeetingMode()),
				cancellationOf(request));
	}

	private static PeerMentoringRequestResponse.@Nullable Cancellation cancellationOf(MentorshipRequest request) {
		Instant at = request.getCancelledAt();
		if (request.getStatus() != MentorshipRequestStatus.CANCELLED || at == null) {
			return null;
		}
		AppUser by = request.getCancelledBy();
		return new PeerMentoringRequestResponse.Cancellation(by == null ? null : by.getId(), at,
				request.getCancelReason());
	}

	@Nullable
	String departmentOf(UUID userId, @Nullable String fallback) {
		return institutionPersonRepository.findFirstByUserIdOrderBySyncedAtDesc(userId)
				.map(InstitutionPerson::getDepartmentName)
				.orElse(fallback);
	}

	private static boolean matches(PeerMentorCardResponse card, String needle) {
		return contains(card.fullName(), needle) || contains(card.department(), needle)
				|| contains(card.helpWith(), needle);
	}

	private static boolean contains(@Nullable String text, String needle) {
		return text != null && text.toLowerCase(TR).contains(needle);
	}

	private static @Nullable Integer parseYear(@Nullable String text) {
		if (text == null) {
			return null;
		}
		String digits = text.replaceAll("\\D", "");
		return digits.isEmpty() ? null : Integer.valueOf(digits.substring(0, 1));
	}
}
