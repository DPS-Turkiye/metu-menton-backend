package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateMentorAvailabilityRuleRequest;
import com.dps.teknokent.dto.requests.CreateMentorAvailabilitySlotRequest;
import com.dps.teknokent.dto.requests.MentorAvailabilityExceptionRequest;
import com.dps.teknokent.dto.requests.MentorProgramRoleRequest;
import com.dps.teknokent.dto.requests.StudentProfileRequest;
import com.dps.teknokent.dto.requests.UpdateMentorAvailabilitySettingsRequest;
import com.dps.teknokent.dto.requests.UpdateMentorProfileRequest;
import com.dps.teknokent.dto.responses.MentorAvailabilityExceptionResponse;
import com.dps.teknokent.dto.responses.MentorAvailabilityRuleResponse;
import com.dps.teknokent.dto.responses.MentorAvailabilitySettingsResponse;
import com.dps.teknokent.dto.responses.MentorAvailabilitySlotResponse;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.dto.responses.MentorProgramResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorAvailabilityException;
import com.dps.teknokent.entity.MentorAvailabilityRule;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorExperience;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MentorAvailabilityExceptionRepository;
import com.dps.teknokent.repository.MentorAvailabilityRuleRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorCount;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorProgramName;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.util.TextUtils;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MentorProfileService {

	private final MentorProfileRepository mentorProfileRepository;
	private final MentorAvailabilityRuleRepository mentorAvailabilityRuleRepository;
	private final MentorAvailabilityExceptionRepository mentorAvailabilityExceptionRepository;
	private final MentorAvailabilitySlotRepository mentorAvailabilitySlotRepository;
	private final DomainLookupService domainLookupService;
	private final MentorshipRepository mentorshipRepository;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final ProgramMentorRepository programMentorRepository;
	private final MenteeProgramService menteeProgramService;
	private final MentorSlotHolds mentorSlotHolds;
	private final MentorEmailAccess mentorEmailAccess;

	private static final List<MentorshipStatus> ONGOING_MENTORSHIP = List.of(
			MentorshipStatus.PLANNED, MentorshipStatus.ACTIVE, MentorshipStatus.PAUSED);
	/** The support areas that mark a request as peer mentoring. */
	static final List<String> PEER_CATEGORIES = Arrays.stream(PeerTopicCategory.values()).map(Enum::name)
			.toList();

	@Transactional(readOnly = true)
	public List<MentorProfileResponse> findAll() {
		return withActivity(approvedMentors());
	}

	/**
	 * The directory as {@code actorId} sees it: a mentee in a program gets only that program's accepted mentors,
	 * and e-mails only go where {@link MentorEmailAccess} allows.
	 */
	@Transactional(readOnly = true)
	public List<MentorProfileResponse> findReachable(UUID actorId) {
		List<MentorProfileResponse> mentors = menteeProgramService.reachableMentorIds(actorId)
				.map(ids -> withActivity(approvedMentors().stream()
						.filter(profile -> ids.contains(profile.getId()))
						.toList()))
				.orElseGet(this::findAll);
		return mentorEmailAccess.asSeenBy(actorId, mentors);
	}

	/** Every approved mentor of {@code mentorIds} except one, for offering someone else. */
	@Transactional(readOnly = true)
	public List<MentorProfileResponse> findAmongExcept(Set<UUID> mentorIds, UUID excludedMentorId) {
		return withActivity(approvedMentors().stream()
				.filter(profile -> mentorIds.contains(profile.getId()) && !profile.getId().equals(excludedMentorId))
				.toList());
	}

	@Transactional(readOnly = true)
	public List<MentorProfileResponse> findAllExcept(UUID excludedMentorId) {
		return withActivity(approvedMentors().stream()
				.filter(profile -> !profile.getId().equals(excludedMentorId))
				.toList());
	}

	/**
	 * Rules are weekly and local ("Salı 14:00-17:00"), but a bookable slot is a
	 * concrete instant, so rules are materialised over a rolling horizon. Turkey
	 * has a single fixed offset, so one business zone is enough here; a mentor
	 * working from another zone would need this stored per profile.
	 */
	private static final ZoneId BUSINESS_ZONE = ZoneId.of("Europe/Istanbul");
	private static final int HORIZON_WEEKS = 8;

	@Transactional(readOnly = true)
	public List<MentorAvailabilityRuleResponse> findAvailabilityRules(UUID mentorId) {
		requireMentor(mentorId);
		return mentorAvailabilityRuleRepository.findByMentorIdOrderByDayOfWeekAscStartTimeAsc(mentorId)
				.stream()
				.map(MentorAvailabilityRuleResponse::fromEntity)
				.toList();
	}

	/** Where the mentor meets face to face (a peer mentor names it), or null when they meet online only. */
	@Transactional(readOnly = true)
	public @Nullable String meetingPlaceOf(UUID mentorId) {
		return mentorProfileRepository.findOneById(mentorId)
				.map(profile -> TextUtils.normalizeOptional(profile.getMeetingPlace()))
				.orElse(null);
	}

	@Transactional(readOnly = true)
	public MentorAvailabilitySettingsResponse findAvailabilitySettings(UUID mentorId) {
		MentorProfile profile = mentorProfileRepository.findOneById(mentorId)
				.orElseThrow(() -> new ResourceNotFoundException("Mentor profile not found: " + mentorId));
		return availabilitySettings(profile);
	}

	@Transactional
	public MentorAvailabilitySettingsResponse updateAvailabilitySettings(
			UUID mentorId, UpdateMentorAvailabilitySettingsRequest request) {
		AppUser mentor = requireMentor(mentorId);
		MentorProfile profile = mentorProfileRepository.findOneById(mentorId)
				.orElseThrow(() -> new ResourceNotFoundException("Mentor profile not found: " + mentorId));
		AvailabilityRules.validateRules(request.rules());
		AvailabilityRules.validateExceptions(request.exceptions());
		mentorAvailabilityRuleRepository.findByMentorIdOrderByDayOfWeekAscStartTimeAsc(mentorId)
				.forEach(rule -> deleteAvailabilityRule(mentorId, rule.getId()));
		mentorAvailabilityExceptionRepository.deleteAll(mentorAvailabilityExceptionRepository.findByMentorId(mentorId));
		// Hibernate flushes inserts before deletes and the dates are unique per mentor,
		// so re-saving unchanged dates would collide with the rows being replaced.
		mentorAvailabilityExceptionRepository.flush();
		if (request.menteeCapacity() != null) {
			profile.setMenteeCapacity(request.menteeCapacity());
		}
		profile.setDefaultMeetingDurationMinutes(request.defaultMeetingDurationMinutes());
		profile.setMeetingBufferMinutes(request.meetingBufferMinutes());
		mentorProfileRepository.save(profile);
		request.exceptions().forEach(exception -> saveException(mentor, exception));
		request.rules().forEach(rule -> createAvailabilityRule(mentorId, rule));
		removeUnbookedSlotsInExceptions(mentorId);
		return availabilitySettings(profile);
	}

	private MentorAvailabilitySettingsResponse availabilitySettings(MentorProfile profile) {
		UUID mentorId = profile.getId();
		return new MentorAvailabilitySettingsResponse(
				mentorAvailabilityRuleRepository.findByMentorIdOrderByDayOfWeekAscStartTimeAsc(mentorId).stream()
						.map(MentorAvailabilityRuleResponse::fromEntity).toList(),
				mentorAvailabilityExceptionRepository.findByMentorIdOrderByStartsOnAsc(mentorId).stream()
						.map(MentorAvailabilityExceptionResponse::fromEntity).toList(),
				profile.getMenteeCapacity(),
				profile.getDefaultMeetingDurationMinutes(), profile.getMeetingBufferMinutes());
	}

	private void saveException(AppUser mentor, MentorAvailabilityExceptionRequest request) {
		MentorAvailabilityException exception = new MentorAvailabilityException();
		exception.setMentor(mentor);
		exception.setStartsOn(request.startsOn());
		exception.setEndsOn(request.endsOn());
		exception.setReason(request.reason() == null || request.reason().isBlank() ? null : request.reason().trim());
		mentorAvailabilityExceptionRepository.save(exception);
	}

	private void removeUnbookedSlotsInExceptions(UUID mentorId) {
		Predicate<Instant> taken = mentorSlotHolds.takenFor(mentorId);
		mentorAvailabilitySlotRepository.findByMentorIdAndStartsAtAfterOrderByStartsAtAsc(mentorId, Instant.now())
				.stream()
				.filter(slot -> isExcluded(mentorId, slot.getStartsAt().atZone(BUSINESS_ZONE).toLocalDate()))
				.filter(slot -> !taken.test(slot.getStartsAt()))
				.forEach(mentorAvailabilitySlotRepository::delete);
	}

	@Transactional
	public MentorAvailabilityRuleResponse createAvailabilityRule(
			UUID mentorId, CreateMentorAvailabilityRuleRequest request) {
		AppUser mentor = requireMentor(mentorId);
		if (!request.endTime().isAfter(request.startTime())) {
			throw new InvalidRequestException("Availability must end after it starts");
		}
		short day = (short) request.dayOfWeek().getValue();
		if (mentorAvailabilityRuleRepository
				.existsByMentorIdAndDayOfWeekAndStartTime(mentorId, day, request.startTime())) {
			throw new InvalidRequestException("A rule already starts at this time on that day");
		}

		MentorAvailabilityRule rule = new MentorAvailabilityRule();
		rule.setMentor(mentor);
		rule.setDay(request.dayOfWeek());
		rule.setStartTime(request.startTime());
		rule.setEndTime(request.endTime());
		rule.setSlotMinutes(AvailabilityRules.slotMinutes(request));
		rule.setCreatedAt(Instant.now());
		MentorAvailabilityRule saved = mentorAvailabilityRuleRepository.saveAndFlush(rule);

		materialise(mentor, saved);
		return MentorAvailabilityRuleResponse.fromEntity(saved);
	}

	/**
	 * Withdraws the rule and the future slots it generated. Booked slots are kept:
	 * a mentee has already committed to them, and a mentor changing next month's
	 * pattern must not silently cancel an agreed meeting.
	 */
	@Transactional
	public void deleteAvailabilityRule(UUID mentorId, UUID ruleId) {
		requireMentor(mentorId);
		MentorAvailabilityRule rule = mentorAvailabilityRuleRepository
				.findByIdAndMentorId(ruleId, mentorId)
				.orElseThrow(() -> new ResourceNotFoundException("Availability rule not found: " + ruleId));

		// Booked, or held by a mentee's open request: both keep their slot.
		Predicate<Instant> taken = mentorSlotHolds.takenFor(mentorId);
		List<MentorAvailabilitySlot> removable = new ArrayList<>();
		for (MentorAvailabilitySlot slot : mentorAvailabilitySlotRepository.findByRuleIdAndStartsAtAfter(ruleId,
				Instant.now())) {
			if (taken.test(slot.getStartsAt())) {
				// A kept slot still pointing at the deleted rule makes Hibernate refuse the flush.
				slot.setRule(null);
			} else {
				removable.add(slot);
			}
		}
		mentorAvailabilitySlotRepository.deleteAll(removable);
		mentorAvailabilityRuleRepository.delete(rule);
	}

	/**
	 * This form has no kind or months, so a peer mentor's card sent back through it unchanged keeps its own instead of
	 * losing them; a line with another title is a new line.
	 */
	private static MentorExperience keepCardFields(MentorExperience line, MentorExperience previous) {
		if (previous.getKind() != null && previous.getTitle().equals(line.getTitle())) {
			line.setKind(previous.getKind());
			line.setStartedOn(previous.getStartedOn());
			line.setEndedOn(previous.getEndedOn());
		}
		return line;
	}

	private void materialise(AppUser mentor, MentorAvailabilityRule rule) {
		ZonedDateTime cursor = ZonedDateTime.now(BUSINESS_ZONE)
				.with(TemporalAdjusters.nextOrSame(rule.day()))
				.with(rule.getStartTime());
		ZonedDateTime horizon = ZonedDateTime.now(BUSINESS_ZONE).plusWeeks(HORIZON_WEEKS);

		// From a day back, so a kept meeting that is running now counts too.
		List<MentorAvailabilitySlot> existing = mentorAvailabilitySlotRepository
				.findByMentorIdAndStartsAtAfterOrderByStartsAtAsc(mentor.getId(),
						Instant.now().minus(Duration.ofDays(1)));
		List<MentorAvailabilitySlot> created = new ArrayList<>();
		while (cursor.isBefore(horizon)) {
			ZonedDateTime dayEnd = cursor.with(rule.getEndTime());
			for (ZonedDateTime at = cursor; !at.plusMinutes(rule.getSlotMinutes()).isAfter(dayEnd); at = at
					.plusMinutes(rule.getSlotMinutes())) {
				Instant startsAt = at.toInstant();
				// Skip anything already past, and anything overlapping a slot added by hand or kept for a booking:
				// with another session length, a new slot can start inside a booked hour.
				if (!startsAt.isAfter(Instant.now())
						|| isExcluded(mentor.getId(), at.toLocalDate())
						|| overlapsAny(existing, startsAt, rule.getSlotMinutes())) {
					continue;
				}
				MentorAvailabilitySlot slot = new MentorAvailabilitySlot();
				slot.setMentor(mentor);
				slot.setStartsAt(startsAt);
				slot.setDurationMinutes(rule.getSlotMinutes());
				slot.setRule(rule);
				slot.setCreatedAt(Instant.now());
				created.add(slot);
			}
			cursor = cursor.plusWeeks(1);
		}
		mentorAvailabilitySlotRepository.saveAll(created);
	}

	private static boolean overlapsAny(List<MentorAvailabilitySlot> slots, Instant startsAt, int minutes) {
		Instant endsAt = startsAt.plus(Duration.ofMinutes(minutes));
		return slots.stream().anyMatch(slot -> slot.getStartsAt().isBefore(endsAt)
				&& slot.getStartsAt().plus(Duration.ofMinutes(slot.getDurationMinutes())).isAfter(startsAt));
	}

	private boolean isExcluded(UUID mentorId, LocalDate day) {
		return mentorAvailabilityExceptionRepository
				.existsByMentorIdAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(mentorId, day, day);
	}

	private List<MentorProfile> approvedMentors() {
		return mentorProfileRepository.findAllByUserStatusOrderBySortOrderAsc(UserAccountStatus.APPROVED);
	}

	// Counts come from grouped queries so a mentor list costs four queries, not four per mentor.
	private List<MentorProfileResponse> withActivity(List<MentorProfile> profiles) {
		if (profiles.isEmpty()) {
			return List.of();
		}
		List<UUID> ids = profiles.stream().map(MentorProfile::getId).toList();
		Map<UUID, Long> active = activeMentees(ids);
		Map<UUID, Long> completed = totals(
				mentorshipRepository.countMentorshipsByMentor(ids, MentorshipStatus.COMPLETED));
		Map<UUID, List<MentorProgramResponse>> programs = programMentorRepository
				.findProgramNamesByMentorIds(ids, ProgramMentorStatus.ACCEPTED).stream()
				.collect(Collectors.groupingBy(MentorProgramName::getMentorId,
						Collectors.mapping(row -> new MentorProgramResponse(
								row.getProgramId(), row.getProgramName(), row.getProgramStatus(), row.getRole()),
								Collectors.toList())));
		return profiles.stream()
				.map(profile -> MentorProfileResponse.fromEntity(profile).withActivity(
						active.getOrDefault(profile.getId(), 0L),
						completed.getOrDefault(profile.getId(), 0L),
						programs.getOrDefault(profile.getId(), List.of())))
				.toList();
	}

	/**
	 * How many mentees each mentor has now, across programs: the teams of their running mentorships and the students
	 * of their peer matches, since accepting a peer request makes no mentorship.
	 */
	@Transactional(readOnly = true)
	public Map<UUID, Long> activeMentees(Collection<UUID> mentorIds) {
		if (mentorIds.isEmpty()) {
			return Map.of();
		}
		Map<UUID, Long> active = new HashMap<>(
				totals(mentorshipRepository.countOrganizationsByMentor(mentorIds, ONGOING_MENTORSHIP)));
		totals(mentorshipRequestRepository.countRunningMatchesByMentor(mentorIds, PEER_CATEGORIES))
				.forEach((mentorId, matches) -> active.merge(mentorId, matches, Long::sum));
		return active;
	}

	/**
	 * Whether the mentor's every place is taken. A path that gives a place away asks while holding the mentor's lock
	 * ({@link MentorSlotHolds}), so two of them can't both take the last one.
	 */
	@Transactional(readOnly = true)
	public boolean isFull(UUID mentorId) {
		return mentorProfileRepository.findById(mentorId)
				.map(MentorProfile::getMenteeCapacity)
				.filter(capacity -> activeMentees(List.of(mentorId)).getOrDefault(mentorId, 0L) >= capacity)
				.isPresent();
	}

	private static Map<UUID, Long> totals(List<MentorCount> counts) {
		return counts.stream().collect(Collectors.toMap(MentorCount::getMentorId, MentorCount::getTotal));
	}

	@Transactional(readOnly = true)
	public MentorProfileResponse findById(UUID id) {
		return mentorProfileRepository.findOneById(id)
				.map(profile -> withActivity(List.of(profile)).getFirst())
				.orElseThrow(() -> new ResourceNotFoundException("Mentor not found: " + id));
	}

	/**
	 * A mentor's profile as {@code actorId} may read it. Anyone reads an approved mentor. Before approval (and
	 * after a rejection) only the mentor reads their own: onboarding fills the profile in while they are PENDING.
	 * The e-mail goes only where {@link MentorEmailAccess} allows.
	 */
	@Transactional(readOnly = true)
	public MentorProfileResponse findReadable(UUID id, UUID actorId) {
		requireReadable(id, actorId);
		return mentorEmailAccess.asSeenBy(actorId, findById(id));
	}

	/** The mentor's open slots, under the same rule as {@link #findReadable}. */
	@Transactional(readOnly = true)
	public List<MentorAvailabilitySlotResponse> findReadableAvailability(UUID mentorId, UUID actorId) {
		requireReadable(mentorId, actorId);
		return findAvailability(mentorId);
	}

	// Missing and not-yet-approved answer alike, so the endpoint does not tell which ids are waiting accounts.
	private void requireReadable(UUID mentorId, UUID actorId) {
		if (mentorId.equals(actorId)) {
			return;
		}
		boolean approved = mentorProfileRepository.findOneById(mentorId)
				.map(profile -> profile.getUser().getStatus() == UserAccountStatus.APPROVED)
				.orElse(false);
		if (!approved) {
			throw new ResourceNotFoundException("Mentor not found: " + mentorId);
		}
	}

	@Transactional(readOnly = true)
	public List<MentorAvailabilitySlotResponse> findAvailability(UUID mentorId) {
		requireMentor(mentorId);
		// A time held by a mentee's open request reads as booked: no one else can take it.
		Predicate<Instant> taken = mentorSlotHolds.takenFor(mentorId);
		return mentorAvailabilitySlotRepository
				.findByMentorIdAndStartsAtAfterOrderByStartsAtAsc(mentorId, Instant.now())
				.stream()
				.map(slot -> new MentorAvailabilitySlotResponse(
						slot.getId(),
						slot.getStartsAt(),
						slot.getDurationMinutes(),
						taken.test(slot.getStartsAt())))
				.toList();
	}

	@Transactional
	public MentorAvailabilitySlotResponse createAvailabilitySlot(UUID mentorId,
			CreateMentorAvailabilitySlotRequest request) {
		AppUser mentor = requireMentor(mentorId);
		if (!request.startsAt().isAfter(Instant.now())) {
			throw new InvalidRequestException("Availability slot must be in the future");
		}
		if (mentorAvailabilitySlotRepository.existsByMentorIdAndStartsAt(mentorId, request.startsAt())) {
			throw new InvalidRequestException("A slot already exists at this time");
		}

		MentorAvailabilitySlot slot = new MentorAvailabilitySlot();
		slot.setMentor(mentor);
		slot.setStartsAt(request.startsAt());
		slot.setDurationMinutes(request.durationMinutes() != null ? request.durationMinutes() : 60);
		MentorAvailabilitySlot saved = mentorAvailabilitySlotRepository.saveAndFlush(slot);
		return new MentorAvailabilitySlotResponse(saved.getId(), saved.getStartsAt(), saved.getDurationMinutes(),
				false);
	}

	@Transactional
	public MentorProfileResponse updateProfile(UUID mentorId, UpdateMentorProfileRequest request) {
		requireMentor(mentorId);
		MentorProfile profile = mentorProfileRepository.findOneById(mentorId)
				.orElseThrow(() -> new ResourceNotFoundException("Mentor profile not found: " + mentorId));

		profile.setProfessionalTitle(request.professionalTitle());
		profile.setCompany(request.company());
		profile.setAvailabilityLabel(request.availabilityLabel());
		profile.setResponseTimeLabel(request.responseTimeLabel());
		profile.setMeetingMode(request.meetingMode());
		profile.setCommunicationPreference(request.communicationPreference());
		profile.setMentoringStyle(request.mentoringStyle());
		profile.setFitLabel(request.fitLabel());
		profile.setExperienceLevel(request.experienceLevel());
		profile.setSectorExperience(request.sectorExperience());
		profile.setStartupStages(request.startupStages());
		profile.getSpecialties().clear();
		profile.getSpecialties().addAll(request.specialties());
		// Both are optional so an older client that never sends them cannot wipe them.
		if (request.menteeCapacity() != null) {
			profile.setMenteeCapacity(request.menteeCapacity());
		}
		if (request.experiences() != null) {
			List<MentorExperience> before = List.copyOf(profile.getExperiences());
			profile.getExperiences().clear();
			for (int index = 0; index < request.experiences().size(); index++) {
				MentorExperience line = request.experiences().get(index).toEntity();
				profile.getExperiences().add(index < before.size() ? keepCardFields(line, before.get(index)) : line);
			}
		}
		if (request.educations() != null) {
			profile.getEducations().clear();
			request.educations().forEach(education -> profile.getEducations().add(education.toEntity()));
		}
		if (request.about() != null) {
			profile.setAbout(request.about().trim());
		}
		if (request.meetingFrequency() != null) {
			profile.setMeetingFrequency(request.meetingFrequency());
		}
		if (request.prepFileRequirement() != null) {
			profile.setPrepFileRequirement(request.prepFileRequirement());
		}
		if (request.languages() != null) {
			profile.getLanguages().clear();
			request.languages().stream().distinct().forEach(profile.getLanguages()::add);
		}
		if (request.studentProfile() != null) {
			applyStudentProfile(profile, request.studentProfile());
		}
		if (request.offerings() != null) {
			profile.getOfferings().clear();
			profile.getOfferings().addAll(TextUtils.normalizedList(request.offerings()));
		}
		if (request.programRoles() != null) {
			request.programRoles().forEach(programRole -> updateProgramRole(mentorId, programRole));
		}

		return withActivity(List.of(mentorProfileRepository.saveAndFlush(profile))).getFirst();
	}

	@Transactional
	public void deleteAvailabilitySlot(UUID mentorId, UUID slotId) {
		requireMentor(mentorId);
		MentorAvailabilitySlot slot = mentorAvailabilitySlotRepository.findById(slotId)
				.orElseThrow(() -> new ResourceNotFoundException("Availability slot not found: " + slotId));
		if (!slot.getMentor().getId().equals(mentorId)) {
			throw new InvalidRequestException("This slot does not belong to the given mentor");
		}
		if (mentorSlotHolds.isTaken(mentorId, slot.getStartsAt())) {
			throw new InvalidRequestException(
					"Cannot remove a slot that has a scheduled meeting or is held by an open request");
		}
		mentorAvailabilitySlotRepository.delete(slot);
	}

	private void updateProgramRole(UUID mentorId, MentorProgramRoleRequest programRole) {
		ProgramMentor membership = programMentorRepository
				.findByProgramIdAndMentorId(programRole.programId(), mentorId)
				.filter(row -> row.getStatus() == ProgramMentorStatus.ACCEPTED)
				.orElseThrow(() -> new InvalidRequestException("You are not a mentor in this program."));
		String role = TextUtils.trim(programRole.role());
		membership.setRole(role == null || role.isBlank() ? null : role);
		programMentorRepository.save(membership);
	}

	private AppUser requireMentor(UUID mentorId) {
		AppUser mentor = domainLookupService.requireUser(mentorId);
		if (!mentor.has(UserRole.MENTOR)) {
			throw new InvalidRequestException("User is not a mentor: " + mentorId);
		}
		return mentor;
	}

	private static void applyStudentProfile(MentorProfile profile, StudentProfileRequest student) {
		profile.setDepartment(TextUtils.normalizeOptional(student.department()));
		profile.setStudyYear(TextUtils.normalizeOptional(student.studyYear()));
		profile.setErasmus(TextUtils.normalizeOptional(student.erasmus()));
		profile.getStrongCourses().clear();
		if (student.strongCourses() != null) {
			profile.getStrongCourses().addAll(TextUtils.normalizedList(student.strongCourses()));
		}
		profile.getProjects().clear();
		if (student.projects() != null) {
			profile.getProjects().addAll(TextUtils.normalizedList(student.projects()));
		}
	}
}
