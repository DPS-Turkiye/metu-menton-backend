package com.dps.teknokent.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.config.PeerTrainingProperties;
import com.dps.teknokent.domain.BadgeCode;
import com.dps.teknokent.domain.BadgeKind;
import com.dps.teknokent.domain.BadgeSource;
import com.dps.teknokent.domain.BadgeStatus;
import com.dps.teknokent.domain.GateBadgeState;
import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.BadgeAwardResponse;
import com.dps.teknokent.dto.responses.BadgeCatalogueResponse;
import com.dps.teknokent.dto.responses.GateBadgeRowResponse;
import com.dps.teknokent.dto.responses.PublicBadgeResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.InstitutionPerson;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.PrismTrainingReview;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramMentorRemoval;
import com.dps.teknokent.entity.TrainingAttempt;
import com.dps.teknokent.entity.TrainingProgress;
import com.dps.teknokent.entity.UserBadge;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.InstitutionPersonRepository;
import com.dps.teknokent.repository.MentorCount;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.PrismTrainingReviewRepository;
import com.dps.teknokent.repository.ProgramMentorRemovalRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.TrainingAttemptRepository;
import com.dps.teknokent.repository.TrainingModuleRepository;
import com.dps.teknokent.repository.TrainingProgressRepository;
import com.dps.teknokent.repository.UserBadgeRepository;
import com.dps.teknokent.security.AdminAccess;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * Menton's badges. The gate badge (Akran Mentoru) is awarded in a peer-mentoring program, by the program's
 * coordinator or an admin (or with the program's mentor approval, see {@link #awardAfterMentorApproval}); it
 * grants MENTOR through the account's permissions and makes the person one of the program's mentors.
 * <p>
 * On ODTÜ a coordinator approves each student after their Prism training ({@link PrismTrainingService}); any approved
 * student of the program qualifies, or only its İŞKUR interns while {@link PeerTrainingProperties#internsOnly()} is on.
 * Not here yet, by decision:
 * expiry (D3; {@link BadgeStatus#EXPIRED} is reserved), and what a revoke does to running mentorships (D4). A revoke
 * today ends the badge and the MENTOR permission it gave, and leaves requests, mentorships and the program membership
 * as they are.
 */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(PeerTrainingProperties.class)
public class BadgeService {

	static final BadgeCode GATE = BadgeCode.PEER_MENTOR;
	private static final Set<BadgeCode> GATE_BADGES = Arrays.stream(BadgeCode.values())
			.filter(code -> code.grants() != null)
			.collect(Collectors.toCollection(() -> EnumSet.noneOf(BadgeCode.class)));

	/** Mentorships still going, as the peer mentor directory counts them against a mentor's capacity. */
	private static final List<MentorshipStatus> ONGOING_MENTORSHIP = List.of(MentorshipStatus.PLANNED,
			MentorshipStatus.ACTIVE, MentorshipStatus.PAUSED);

	private final UserBadgeRepository awards;
	private final AppUserRepository users;
	private final ProgramRepository programs;
	private final ProgramMentorRepository programMentors;
	private final ProgramMentorRemovalRepository mentorRemovals;
	private final CoordinatorProgramService coordinatorProgramService;
	private final DomainLookupService domainLookupService;
	private final NotificationService notificationService;
	private final TrainingModuleRepository trainingModules;
	private final TrainingProgressRepository trainingProgress;
	private final TrainingAttemptRepository trainingAttempts;
	private final InstitutionPersonRepository institutionPeople;
	private final MentorProfileRepository mentorProfiles;
	private final MentorshipRepository mentorships;
	private final PrismTrainingReviewRepository prismReviews;
	private final PersonPhotoService personPhotoService;
	private final IskurInternService iskurInterns;
	private final PeerTrainingProperties peerTraining;

	public List<BadgeCatalogueResponse> catalogue() {
		return Arrays.stream(BadgeCode.values()).map(BadgeCatalogueResponse::of).toList();
	}

	/** Every award of the signed-in person, revoked ones and their reasons included. */
	@Transactional(readOnly = true)
	public List<BadgeAwardResponse> mine(UUID actorId) {
		List<UserBadge> own = awards.findByUserIdOrderByAwardedAtDesc(domainLookupService.requireUser(actorId).getId());
		Map<UUID, String> names = programNames(own.stream().map(UserBadge::getProgramId).toList());
		return own.stream().map(award -> BadgeAwardResponse.of(award, names.get(award.getProgramId()))).toList();
	}

	/**
	 * Another person's active badges for the caller, if the caller may see that person at all (the photo rule,
	 * {@link PersonPhotoService#canSeePhoto}). Otherwise "not found", the same as for an unknown id.
	 */
	@Transactional(readOnly = true)
	public List<PublicBadgeResponse> publicFor(UUID actorId, UUID userId) {
		if (!personPhotoService.canSee(actorId, userId)) {
			throw new ResourceNotFoundException("Person not found: " + userId);
		}
		return publicOf(userId);
	}

	/** What anyone who can see the person sees (D5): active badges only. Callers check who that is. */
	@Transactional(readOnly = true)
	public List<PublicBadgeResponse> publicOf(UUID userId) {
		return awards.findByUserIdAndStatusOrderByAwardedAtDesc(userId, BadgeStatus.ACTIVE).stream()
				.map(PublicBadgeResponse::of)
				.toList();
	}

	/**
	 * Katılımcılar's roster for a peer program: its students, its accepted mentors and anyone who ever held its
	 * gate badge, each with where they stand. {@code state} narrows it (Akran Mentorları = ACTIVE).
	 */
	@Transactional(readOnly = true)
	public List<GateBadgeRowResponse> roster(UUID actorId, UUID programId, GateBadgeState state) {
		Program program = requirePeerProgram(actorId, programId);
		Map<UUID, UserBadge> latest = latestByUser(awards.findByProgramIdAndBadgeCodeOrderByAwardedAtDesc(
				program.getId(), GATE));
		Map<UUID, AppUser> people = new LinkedHashMap<>();
		users.findByProgramIdAndPermissionAndStatusOrderByCreatedAtAsc(program.getId(), UserRole.MENTEE,
				UserAccountStatus.APPROVED).forEach(user -> people.put(user.getId(), user));
		Set<UUID> others = new LinkedHashSet<>(latest.keySet());
		programMentors.findByProgramIdOrderByCreatedAtAsc(program.getId()).stream()
				.filter(membership -> membership.getStatus() == ProgramMentorStatus.ACCEPTED)
				.forEach(membership -> others.add(membership.getMentorId()));
		users.findAllById(others).forEach(user -> people.putIfAbsent(user.getId(), user));
		Map<UUID, GateBadgeRowResponse.Training> training = trainingOf(program.getId(), people.keySet());
		Map<UUID, GateBadgeRowResponse.Profile> profiles = profilesOf(people.keySet());
		Map<UUID, GateBadgeRowResponse.Prism> prism = prismOf(program.getId(), people.keySet());
		Set<UUID> interns = iskurInternsOf(program);
		return people.values().stream()
				.map(person -> row(person, program, latest.get(person.getId()),
						training.getOrDefault(person.getId(), GateBadgeRowResponse.Training.NONE),
						profiles.get(person.getId()), prism.get(person.getId()), interns.contains(person.getId())))
				.filter(row -> state == null || row.state() == state)
				.sorted((left, right) -> left.fullName().compareToIgnoreCase(right.fullName()))
				.toList();
	}

	/** The admin's Öğrenciler list: everyone in a peer program, with their gate badge state there. */
	@Transactional(readOnly = true)
	public List<GateBadgeRowResponse> students(UUID actorId, GateBadgeState state) {
		AdminAccess.requireAdmin(domainLookupService.requireUser(actorId), "error.badgeAdminOnly");
		// One row per approved student, in their semester or (programId null) in none, with their latest gate award
		// in that semester: the one a coordinator or admin can revoke there (a carried badge is awarded again in the
		// new semester, so it shows).
		Map<UUID, Program> studentPrograms = programs.findByProgramTypeIn(EnumSet.of(ProgramType.SEMESTER,
				ProgramType.PEER_MENTORING)).stream()
				.collect(Collectors.toMap(Program::getId, Function.identity()));
		Map<UUID, UserBadge> latest = new LinkedHashMap<>();
		Map<String, UserBadge> latestIn = new LinkedHashMap<>();
		awards.findByBadgeCodeOrderByAwardedAtDesc(GATE).forEach(award -> {
			latest.putIfAbsent(award.getUserId(), award);
			latestIn.putIfAbsent(award.getUserId() + "|" + award.getProgramId(), award);
		});
		List<AppUser> students = users.findByPermissionAndStatusOrderByFullNameAsc(UserRole.MENTEE,
				UserAccountStatus.APPROVED);
		Map<UUID, List<AppUser>> byProgram = new LinkedHashMap<>();
		List<GateBadgeRowResponse> rows = new ArrayList<>();
		for (AppUser student : students) {
			Program program = student.getProgramId() == null ? null : studentPrograms.get(student.getProgramId());
			if (program == null) {
				// In no semester: no award to show or revoke here.
				rows.add(row(student, null, null, false));
			} else {
				byProgram.computeIfAbsent(program.getId(), id -> new ArrayList<>()).add(student);
			}
		}
		// A gate holder who is not one of the approved students (a mentor's own account) shows under the semester of
		// their latest gate award, as before semesters.
		Set<UUID> listed = students.stream().map(AppUser::getId).collect(Collectors.toSet());
		Map<UUID, AppUser> holders = users.findAllById(latest.keySet().stream()
				.filter(id -> !listed.contains(id))
				.collect(Collectors.toSet())).stream()
				.filter(holder -> holder.getStatus() == UserAccountStatus.APPROVED)
				.collect(Collectors.toMap(AppUser::getId, Function.identity()));
		holders.values().forEach(holder -> {
			UserBadge award = latest.get(holder.getId());
			Program program = award == null || award.getProgramId() == null ? null
					: studentPrograms.get(award.getProgramId());
			if (program != null && program.getStatus() != ProgramStatus.COMPLETED) {
				byProgram.computeIfAbsent(program.getId(), id -> new ArrayList<>()).add(holder);
			}
		});
		byProgram.forEach((programId, members) -> {
			Program program = studentPrograms.get(programId);
			Map<UUID, GateBadgeRowResponse.Training> training = trainingOf(programId,
					members.stream().map(AppUser::getId).toList());
			Set<UUID> interns = iskurInternsOf(program);
			members.forEach(student -> rows.add(row(student, program, latestIn.get(student.getId() + "|" + programId),
					training.getOrDefault(student.getId(), GateBadgeRowResponse.Training.NONE), null, null,
					interns.contains(student.getId()))));
		});
		return rows.stream()
				.filter(row -> state == null || row.state() == state)
				.sorted((left, right) -> left.fullName().compareToIgnoreCase(right.fullName()))
				.toList();
	}

	/**
	 * Bölüm · sınıf, and for a peer mentor the categories and mentee load, of each person on a roster. The load counts
	 * the mentorships still going, as the peer mentor directory does; it is the mentor's, across programs.
	 */
	private Map<UUID, GateBadgeRowResponse.Profile> profilesOf(Collection<UUID> userIds) {
		if (userIds.isEmpty()) {
			return Map.of();
		}
		Map<UUID, InstitutionPerson> records = new LinkedHashMap<>();
		for (InstitutionPerson record : institutionPeople.findByUserIdIn(userIds)) {
			if (record.getUser() != null) {
				records.merge(record.getUser().getId(), record, BadgeService::newerRecord);
			}
		}
		Map<UUID, MentorProfile> mentors = mentorProfiles.findAllById(userIds).stream()
				.collect(Collectors.toMap(MentorProfile::getId, Function.identity()));
		Map<UUID, Long> active = mentors.isEmpty() ? Map.of()
				: mentorships.countOrganizationsByMentor(mentors.keySet(), ONGOING_MENTORSHIP).stream()
						.collect(Collectors.toMap(MentorCount::getMentorId, MentorCount::getTotal));
		Map<UUID, GateBadgeRowResponse.Profile> profiles = new LinkedHashMap<>();
		for (UUID userId : userIds) {
			@Nullable
			InstitutionPerson record = records.get(userId);
			@Nullable
			MentorProfile mentor = mentors.get(userId);
			profiles.put(userId, new GateBadgeRowResponse.Profile(
					record == null ? null : record.getDepartmentName(),
					record == null ? null : record.getClassYear(),
					mentor != null,
					mentor == null ? List.of() : mentor.getCategoryLevels().keySet().stream().sorted().toList(),
					active.getOrDefault(userId, 0L),
					mentor == null ? null : mentor.getMenteeCapacity()));
		}
		return profiles;
	}

	/** The latest synced record; on a tie the higher id, so the same record wins on every call. */
	private static InstitutionPerson newerRecord(InstitutionPerson a, InstitutionPerson b) {
		int bySync = a.getSyncedAt().compareTo(b.getSyncedAt());
		if (bySync != 0) {
			return bySync > 0 ? a : b;
		}
		return a.getId().compareTo(b.getId()) >= 0 ? a : b;
	}

	/** The Prism training of each person on a program's roster who has a record of it; for staff only. */
	private Map<UUID, GateBadgeRowResponse.Prism> prismOf(UUID programId, Collection<UUID> userIds) {
		if (userIds.isEmpty()) {
			return Map.of();
		}
		return prismReviews.findByProgramIdAndUserIdIn(programId, userIds).stream()
				.collect(Collectors.toMap(PrismTrainingReview::getUserId,
						review -> new GateBadgeRowResponse.Prism(review.getCompletedAt(), review.getDecision(),
								review.getDecidedAt(), review.getScore())));
	}

	/**
	 * "Rozet ver" in Katılımcılar: the program's coordinator or an admin awards the gate badge to someone of the
	 * program, never to themselves: an approved student of it, or a mentor already accepted into it (one who
	 * joined by the coordinator's invitation never passed through "Kabul Et").
	 */
	@Transactional
	public GateBadgeRowResponse awardGate(UUID actorId, UUID programId, UUID userId) {
		Program program = requirePeerProgram(actorId, programId);
		AppUser actor = domainLookupService.requireUser(actorId);
		AppUser student = domainLookupService.requireUser(userId);
		requireNotSelf(actor, student);
		if (student.getStatus() != UserAccountStatus.APPROVED || !belongsTo(student, program)) {
			throw new InvalidRequestException(Texts.forRequest("error.badgeNotStudentOfProgram"));
		}
		if (!internRule(program).test(student.getId())) {
			throw new InvalidRequestException(Texts.forRequest("error.badgeInternsOnly"));
		}
		if (activeGate(student.getId(), program.getId()) != null) {
			throw new ConflictException(Texts.forRequest("error.badgeAlreadyActive"));
		}
		UserBadge award = award(student, GATE, program, sourceOf(actor), actor.getId());
		return row(student, program, award, isIskurIntern(program, student));
	}

	/**
	 * Accepting a mentor's request to join a peer program ("Kabul Et" in Onaylar or Mentor Havuzu) is the
	 * coordinator's decision that they mentor there, so it awards the program's gate badge too. Does nothing
	 * outside peer programs, or when the badge is already active.
	 */
	@Transactional
	public void awardAfterMentorApproval(UUID actorId, Program program, AppUser mentor) {
		if (!program.has(ProgramFeature.PEER_MENTORING)
				|| activeGate(mentor.getId(), program.getId()) != null) {
			return;
		}
		AppUser actor = domainLookupService.requireUser(actorId);
		award(mentor, GATE, program, sourceOf(actor), actor.getId());
	}

	/**
	 * The one way a badge is awarded, by hand now and by rules later: the award row, the permission a gate badge
	 * gives, the program membership that makes a peer mentor discoverable there, and the notification.
	 */
	UserBadge award(AppUser holder, BadgeCode code, @Nullable Program program, BadgeSource source,
			@Nullable UUID awardedBy) {
		return award(holder, code, program, source, awardedBy, true);
	}

	/** As above; {@code announce = false} awards without a notification (the achievement back-fill). */
	UserBadge award(AppUser holder, BadgeCode code, @Nullable Program program, BadgeSource source,
			@Nullable UUID awardedBy, boolean announce) {
		Instant now = Instant.now();
		UserBadge award = new UserBadge();
		award.setId(UUID.randomUUID());
		award.setUserId(holder.getId());
		award.setBadgeCode(code);
		award.setProgramId(program == null ? null : program.getId());
		award.setStatus(BadgeStatus.ACTIVE);
		award.setSource(source);
		award.setAwardedAt(now);
		award.setAwardedBy(awardedBy);
		awards.save(award);
		if (code.grants() != null) {
			holder.grant(code.grants(), PermissionSource.BADGE, award.getId(), now);
			users.save(holder);
		}
		if (code == GATE && program != null) {
			acceptMembership(program, holder.getId(), now);
		}
		if (announce && code.kind() == BadgeKind.ACHIEVEMENT) {
			String badge = Texts.get(holder, "badge.name." + code.name());
			notificationService.create(holder, NotificationCategory.BADGE,
					Texts.get(holder, "notification.achievementEarned.title", badge),
					Texts.get(holder, "notification.achievementEarned.body", badge), badgesPageOf(holder));
		} else if (announce) {
			notify(holder, "notification.badgeAwarded", code, program, null);
		}
		return award;
	}

	/**
	 * "Rozeti geri al": ends the award and, when no other active gate badge still backs it, the permission it
	 * gave. A permission the person holds for another reason (their own mentor account) stays.
	 */
	@Transactional
	public GateBadgeRowResponse revoke(UUID actorId, UUID programId, UUID awardId, String reason) {
		Program program = requirePeerProgram(actorId, programId);
		AppUser actor = domainLookupService.requireUser(actorId);
		UserBadge award = awards.findById(awardId)
				.filter(found -> program.getId().equals(found.getProgramId()))
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.badgeAwardNotFound")));
		if (award.getStatus() != BadgeStatus.ACTIVE) {
			throw new ConflictException(Texts.forRequest("error.badgeNotActive"));
		}
		String why = reason == null ? "" : reason.trim();
		if (why.isEmpty()) {
			throw new InvalidRequestException(Texts.forRequest("error.badgeRevokeReasonRequired"));
		}
		AppUser holder = domainLookupService.requireUser(award.getUserId());
		requireNotSelf(actor, holder);
		Instant now = Instant.now();
		award.setStatus(BadgeStatus.REVOKED);
		award.setRevokedAt(now);
		award.setRevokedBy(actor.getId());
		award.setReason(why);
		awards.save(award);
		if (award.getBadgeCode().grants() != null) {
			holder.withdraw(PermissionSource.BADGE, permissionsStillGranted(holder.getId()), now);
			users.save(holder);
		}
		notify(holder, "notification.badgeRevoked", award.getBadgeCode(), program, why);
		return row(holder, program, award, isIskurIntern(program, holder));
	}

	private Set<UserRole> permissionsStillGranted(UUID userId) {
		return awards.findByUserIdAndStatusOrderByAwardedAtDesc(userId, BadgeStatus.ACTIVE).stream()
				.map(UserBadge::getBadgeCode)
				.filter(GATE_BADGES::contains)
				.map(BadgeCode::grants)
				.collect(Collectors.toCollection(() -> EnumSet.noneOf(UserRole.class)));
	}

	/**
	 * A semester's Akran mentors who carry over to the next one: approved students with a live gate badge there (active
	 * and not past its expiry), and accepted mentors from before gate badges. Someone whose gate was revoked or ran
	 * out stays behind, even with an accepted row.
	 */
	@Transactional(readOnly = true)
	public Set<UUID> peerMentorIds(UUID programId) {
		return carriedMentors(programId, Instant.now()).keySet();
	}

	/** Each carried mentor with their live gate badge, or {@code null} for an accepted mentor without one. */
	private Map<UUID, @Nullable UserBadge> carriedMentors(UUID programId, Instant now) {
		List<UserBadge> gates = awards.findByProgramIdAndBadgeCodeOrderByAwardedAtDesc(programId, GATE);
		Set<UUID> heldAGate = new HashSet<>();
		Map<UUID, @Nullable UserBadge> live = new LinkedHashMap<>();
		for (UserBadge gate : gates) {
			heldAGate.add(gate.getUserId());
			boolean active = gate.getStatus() == BadgeStatus.ACTIVE
					&& (gate.getExpiresAt() == null || gate.getExpiresAt().isAfter(now));
			if (active) {
				live.putIfAbsent(gate.getUserId(), gate);
			}
		}
		for (ProgramMentor row : programMentors.findByProgramIdOrderByCreatedAtAsc(programId)) {
			if (row.getStatus() == ProgramMentorStatus.ACCEPTED && !heldAGate.contains(row.getMentorId())) {
				live.putIfAbsent(row.getMentorId(), null);
			}
		}
		Set<UUID> approved = users.findAllById(live.keySet()).stream()
				.filter(account -> account.getStatus() == UserAccountStatus.APPROVED && account.has(UserRole.MENTEE))
				.map(AppUser::getId)
				.collect(Collectors.toSet());
		live.keySet().retainAll(approved);
		return live;
	}

	/**
	 * At a semester roll-over the Akran mentors of {@code from} keep mentoring in {@code to} without retraining: each
	 * active gate badge is awarded again there, silently and with the same expiry, which also accepts them in the new
	 * pool; an accepted mentor without one gets an accepted row. The old awards and rows stay as history.
	 */
	@Transactional
	public int carryOverPeerMentors(Program from, Program to, UUID actorId) {
		Instant now = Instant.now();
		Map<UUID, @Nullable UserBadge> carried = carriedMentors(from.getId(), now);
		Map<UUID, AppUser> holders = users.findAllById(carried.keySet()).stream()
				.collect(Collectors.toMap(AppUser::getId, Function.identity()));
		carried.forEach((mentorId, gate) -> {
			AppUser holder = holders.get(mentorId);
			if (gate == null || holder == null) {
				acceptMembership(to, mentorId, now);
			} else if (activeGate(mentorId, to.getId()) == null) {
				UserBadge copy = award(holder, GATE, to, BadgeSource.RULE, actorId, false);
				copy.setExpiresAt(gate.getExpiresAt());
				awards.save(copy);
			} else {
				acceptMembership(to, mentorId, now);
			}
		});
		return carried.size();
	}

	/**
	 * An admin moved {@code person} out of {@code from} ({@code to} null: out of every semester). If they mentor
	 * there, they keep mentoring in {@code to} as at a roll-over; in {@code from} their gate badge is revoked and
	 * their accepted row rejected, both kept as history, with a removal record. True when their mentoring carried
	 * over into {@code to}; false when it ended (a removal, or a semester without peer mentoring) or they had none.
	 */
	@Transactional
	public boolean movePeerMentor(AppUser person, Program from, @Nullable Program to, UUID actorId) {
		Instant now = Instant.now();
		Map<UUID, @Nullable UserBadge> carried = carriedMentors(from.getId(), now);
		boolean mentor = carried.containsKey(person.getId());
		boolean carriesOver = false;
		if (to != null && mentor && to.has(ProgramFeature.PEER_MENTORING)) {
			carriesOver = true;
			UserBadge gate = carried.get(person.getId());
			if (gate != null && activeGate(person.getId(), to.getId()) == null) {
				UserBadge copy = award(person, GATE, to, BadgeSource.ADMIN, actorId, false);
				copy.setExpiresAt(gate.getExpiresAt());
				awards.save(copy);
			} else {
				acceptMembership(to, person.getId(), now);
			}
		}
		boolean revoked = false;
		for (UserBadge gate : awards.findByProgramIdAndBadgeCodeOrderByAwardedAtDesc(from.getId(), GATE)) {
			if (gate.getUserId().equals(person.getId()) && gate.getStatus() == BadgeStatus.ACTIVE) {
				gate.setStatus(BadgeStatus.REVOKED);
				gate.setRevokedAt(now);
				gate.setRevokedBy(actorId);
				gate.setReason(Texts.get(person, "badge.programChangeReason"));
				awards.save(gate);
				revoked = true;
			}
		}
		if (revoked) {
			person.withdraw(PermissionSource.BADGE, permissionsStillGranted(person.getId()), now);
			users.save(person);
		}
		programMentors.findByProgramIdAndMentorId(from.getId(), person.getId())
				.filter(row -> row.getStatus() == ProgramMentorStatus.ACCEPTED)
				.ifPresent(row -> {
					row.setStatus(ProgramMentorStatus.REJECTED);
					row.setDecidedAt(now);
					programMentors.save(row);
					mentorRemovals.save(new ProgramMentorRemoval(person.getId(), from.getId(), actorId, now,
							row.getCreatedAt()));
				});
		return carriesOver;
	}

	private void acceptMembership(Program program, UUID mentorId, Instant now) {
		ProgramMentor membership = programMentors.findByProgramIdAndMentorId(program.getId(), mentorId)
				.orElseGet(() -> {
					ProgramMentor created = new ProgramMentor();
					created.setId(UUID.randomUUID());
					created.setProgramId(program.getId());
					created.setMentorId(mentorId);
					created.setInvitedBy(ProgramMentorInvitedBy.COORDINATOR);
					created.setCreatedAt(now);
					return created;
				});
		if (membership.getStatus() != ProgramMentorStatus.ACCEPTED) {
			membership.setStatus(ProgramMentorStatus.ACCEPTED);
			membership.setDecidedAt(now);
			programMentors.save(membership);
		}
	}

	private void notify(AppUser holder, String key, BadgeCode code, @Nullable Program program,
			@Nullable String reason) {
		String badge = Texts.get(holder, "badge.name." + code.name());
		String programName = program == null ? "" : program.getName();
		notificationService.create(holder, NotificationCategory.BADGE, Texts.get(holder, key + ".title"),
				Texts.get(holder, key + ".body", badge, programName, reason), homeOf(holder));
	}

	/** Where a person sees their badges: a student's Profilim (Rozetlerim); a mentor account's own dashboard. */
	private static String badgesPageOf(AppUser holder) {
		return holder.getRole() == UserRole.MENTOR ? "/mentor-dashboard" : "/student/profile";
	}

	/** A student's peer mentoring page; a mentor account's own dashboard. */
	private static String homeOf(AppUser holder) {
		return holder.getRole() == UserRole.MENTOR ? "/mentor-dashboard" : "/student/peer-mentoring";
	}

	/** The program, when it is a peer program the actor coordinates (or the actor is an admin). */
	Program requirePeerProgram(UUID actorId, UUID programId) {
		Program program = coordinatorProgramService.requireManagedProgram(actorId, programId);
		if (!program.has(ProgramFeature.PEER_MENTORING)) {
			throw new InvalidRequestException(Texts.forRequest("error.badgeNotPeerProgram"));
		}
		coordinatorProgramService.requireAssigned(actorId, program, ProgramFeature.PEER_MENTORING);
		return program;
	}

	/**
	 * Who may hold the program's gate badge under the optional interns-only rule: its İŞKUR interns, as
	 * {@link IskurInternService#internIds} counts them, and nobody in a program without İŞKUR. The one place the rule
	 * lives; with it off, everyone passes.
	 */
	Predicate<UUID> internRule(Program program) {
		if (!peerTraining.internsOnly()) {
			return userId -> true;
		}
		Set<UUID> interns = iskurInternsOf(program);
		return interns::contains;
	}

	/** A student of the program (in any account status) or one of its accepted mentors. */
	boolean belongsTo(AppUser person, Program program) {
		return isStudentOf(person, program) || isAcceptedMentorOf(person, program);
	}

	boolean hasActiveGate(UUID userId, UUID programId) {
		return activeGate(userId, programId) != null;
	}

	/** Whether the person's latest gate badge in the program was taken back (the student's BLOCKED). */
	boolean hasRevokedGate(UUID userId, UUID programId) {
		return awards.findByUserIdOrderByAwardedAtDesc(userId).stream()
				.filter(award -> award.getBadgeCode() == GATE && programId.equals(award.getProgramId()))
				.findFirst()
				.filter(award -> award.getStatus() == BadgeStatus.REVOKED)
				.isPresent();
	}

	private static boolean isStudentOf(AppUser person, Program program) {
		return person.has(UserRole.MENTEE) && program.getId().equals(person.getProgramId());
	}

	private boolean isAcceptedMentorOf(AppUser person, Program program) {
		return programMentors.findByProgramIdAndMentorId(program.getId(), person.getId())
				.filter(membership -> membership.getStatus() == ProgramMentorStatus.ACCEPTED)
				.isPresent();
	}

	static void requireNotSelf(AppUser actor, AppUser holder) {
		if (actor.getId().equals(holder.getId())) {
			throw new InvalidRequestException(Texts.forRequest("error.badgeOwnAccount"));
		}
	}

	static BadgeSource sourceOf(AppUser actor) {
		return actor.has(UserRole.ADMIN) ? BadgeSource.ADMIN : BadgeSource.COORDINATOR;
	}

	private @Nullable UserBadge activeGate(UUID userId, UUID programId) {
		return awards.findFirstByUserIdAndBadgeCodeAndProgramIdAndStatus(userId, GATE, programId, BadgeStatus.ACTIVE)
				.orElse(null);
	}

	private static Map<UUID, UserBadge> latestByUser(List<UserBadge> newestFirst) {
		Map<UUID, UserBadge> latest = new LinkedHashMap<>();
		newestFirst.forEach(award -> latest.putIfAbsent(award.getUserId(), award));
		return latest;
	}

	private Map<UUID, String> programNames(Collection<UUID> programIds) {
		List<UUID> ids = programIds.stream().filter(Objects::nonNull).distinct().toList();
		return ids.isEmpty() ? Map.of()
				: programs.findAllById(ids).stream().collect(Collectors.toMap(Program::getId, Program::getName));
	}

	/** Watched, tries and best score on the program's current training version, for those who started it. */
	private Map<UUID, GateBadgeRowResponse.Training> trainingOf(UUID programId, Collection<UUID> userIds) {
		if (userIds.isEmpty()) {
			return Map.of();
		}
		return trainingModules.findByProgramId(programId).map(module -> {
			int version = module.getCurrentVersion();
			Set<UUID> watched = trainingProgress.findByModuleIdAndVersionAndUserIdIn(module.getId(), version, userIds)
					.stream().map(TrainingProgress::getUserId).collect(Collectors.toSet());
			Map<UUID, List<TrainingAttempt>> tries = trainingAttempts
					.findByModuleIdAndVersionAndUserIdIn(module.getId(), version, userIds).stream()
					.collect(Collectors.groupingBy(TrainingAttempt::getUserId));
			Map<UUID, GateBadgeRowResponse.Training> result = new LinkedHashMap<>();
			for (UUID userId : userIds) {
				List<TrainingAttempt> own = tries.getOrDefault(userId, List.of());
				Integer best = own.stream().map(TrainingAttempt::getScore).max(Integer::compare).orElse(null);
				result.put(userId, new GateBadgeRowResponse.Training(watched.contains(userId), own.size(), best));
			}
			return result;
		}).orElse(Map.of());
	}

	/** The program's İŞKUR interns; none when there is no program or it does not run İŞKUR. */
	private Set<UUID> iskurInternsOf(@Nullable Program program) {
		return program != null && program.has(ProgramFeature.ISKUR) ? iskurInterns.internIds(program.getId())
				: Set.of();
	}

	private boolean isIskurIntern(Program program, AppUser person) {
		return program.has(ProgramFeature.ISKUR) && iskurInterns.isIntern(program.getId(), person.getId());
	}

	private static GateBadgeRowResponse row(AppUser person, @Nullable Program program, @Nullable UserBadge award,
			boolean iskurIntern) {
		return row(person, program, award, GateBadgeRowResponse.Training.NONE, null, null, iskurIntern);
	}

	private static GateBadgeRowResponse row(AppUser person, @Nullable Program program, @Nullable UserBadge award,
			GateBadgeRowResponse.Training training, GateBadgeRowResponse.@Nullable Profile profile,
			GateBadgeRowResponse.@Nullable Prism prism, boolean iskurIntern) {
		return new GateBadgeRowResponse(person.getId(), person.getFullName(), person.getEmail(),
				program == null ? null : program.getId(), program == null ? null : program.getName(),
				GateBadgeState.of(award == null ? null : award.getStatus()),
				award == null ? null : award.getId(), award == null ? null : award.getSource(),
				award == null ? null : award.getAwardedAt(), award == null ? null : award.getRevokedAt(),
				award == null ? null : award.getReason(), training, profile, prism, person.has(UserRole.MENTEE),
				iskurIntern);
	}
}
