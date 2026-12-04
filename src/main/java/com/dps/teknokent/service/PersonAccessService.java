package com.dps.teknokent.service;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.entity.TeamMembership;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.repository.TeamMembershipRepository;
import com.dps.teknokent.security.AdminAccess;
import com.dps.teknokent.util.ProgramCoordination;

import lombok.RequiredArgsConstructor;

/**
 * Who may read a person's account and profile (e-mail, phone, bio). Anyone may read their own, even while
 * pending. Otherwise the caller must be approved and one of: an admin; a teammate (same startup); a mentor with a
 * live request or a mentorship with the person's startup; a member of a startup whose request the mentor accepted
 * or whose mentorship with them has not ended; the coordinator of a program the person is in; a member of a
 * program the person runs (the program page links its coordinator). Taking part in the same program is not
 * enough: admins and coordinators open everyone else's profile from their own dashboards. Coordinators are scoped
 * like the admin profile summary: startup-mentoring programs they run, never through their own pool invites, and
 * never other staff. Everyone else gets "not found", so the endpoints do not confirm who exists. Phone numbers
 * and contact preferences stay with the person and admins: no screen shows them to anyone else.
 */
@Service
@RequiredArgsConstructor
public class PersonAccessService {

	private final DomainLookupService domainLookupService;
	private final TeamMembershipRepository teamMembershipRepository;
	private final ProgramStartupRepository programStartupRepository;
	private final ProgramMentorRepository programMentorRepository;
	private final ProgramRepository programRepository;
	private final ProgramCoordinatorRepository programCoordinatorRepository;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MentorshipRepository mentorshipRepository;
	private final AppUserRepository appUserRepository;

	/** A declined or withdrawn request no longer ties a mentor to the startup. */
	static final Set<MentorshipRequestStatus> LIVE_REQUESTS = EnumSet.of(MentorshipRequestStatus.PENDING,
			MentorshipRequestStatus.MORE_INFO_REQUESTED, MentorshipRequestStatus.COUNTER_PROPOSED,
			MentorshipRequestStatus.ACCEPTED);

	/** A completed or cancelled mentorship no longer opens the mentor to the startup (as in program matching). */
	static final Set<MentorshipStatus> ONGOING_MENTORSHIPS = EnumSet.of(MentorshipStatus.PLANNED,
			MentorshipStatus.ACTIVE, MentorshipStatus.PAUSED);

	@Transactional(readOnly = true)
	public AppUser requireVisible(UUID actorId, UUID personId) {
		AppUser person = domainLookupService.requireUser(personId);
		if (personId.equals(actorId)) {
			return person;
		}
		AppUser actor = domainLookupService.requireUser(actorId);
		if (!sees(actor, person)) {
			throw new ResourceNotFoundException("User not found: " + personId);
		}
		return person;
	}

	/** {@link #requireVisible}'s rule for someone else's account, without the lookups or the "not found". */
	@Transactional(readOnly = true)
	public boolean sees(AppUser actor, AppUser person) {
		return actor.getStatus() == UserAccountStatus.APPROVED && related(actor, person);
	}

	/** Whether the caller also gets the person's phone and contact preferences: only they and approved admins. */
	@Transactional(readOnly = true)
	public boolean seesContactDetails(UUID actorId, UUID personId) {
		if (personId.equals(actorId)) {
			return true;
		}
		AppUser actor = domainLookupService.requireUser(actorId);
		return actor.getStatus() == UserAccountStatus.APPROVED && actor.has(UserRole.ADMIN);
	}

	/**
	 * Whether the account and the full profile carry the person's e-mail, for a caller who may open them. A mentee
	 * gets neither their mentor's nor their program coordinator's: they reach both through Menton's requests and
	 * messages. The person, approved admins, teammates, the coordinators of the person's programs, and a program's
	 * mentors for the people who run it keep it.
	 */
	@Transactional(readOnly = true)
	public boolean seesEmail(UUID actorId, UUID personId) {
		if (personId.equals(actorId)) {
			return true;
		}
		AppUser actor = domainLookupService.requireUser(actorId);
		if (actor.getStatus() != UserAccountStatus.APPROVED) {
			return false;
		}
		AppUser person = domainLookupService.requireUser(personId);
		return actor.has(UserRole.ADMIN) || sameStartup(actor, person) || coordinatesProgramOf(actor, person)
				|| (actor.has(UserRole.MENTOR) && coordinatesAnyOf(person, acceptedPools(actor)));
	}

	/** The account list: approved admins only. */
	@Transactional(readOnly = true)
	public void requireAdmin(UUID actorId) {
		AdminAccess.requireAdmin(domainLookupService.requireUser(actorId));
	}

	private boolean related(AppUser actor, AppUser person) {
		if (actor.has(UserRole.ADMIN) || sameStartup(actor, person)
				|| mentorOf(actor, person) || theirMentor(actor, person)) {
			return true;
		}
		return coordinatesProgramOf(actor, person) || coordinatesAnyOf(person, memberPrograms(actor));
	}

	private static boolean sameStartup(AppUser actor, AppUser person) {
		Organization startup = actor.getOrganization();
		return startup != null && !startup.isPersonal() && person.getOrganization() != null
				&& startup.getId().equals(person.getOrganization().getId());
	}

	/** A live request the person's startup (or personal team) sent the mentor, or a mentorship between them. */
	private boolean mentorOf(AppUser mentor, AppUser person) {
		Organization organization = person.getOrganization();
		if (!mentor.has(UserRole.MENTOR) || organization == null) {
			return false;
		}
		return mentorshipRequestRepository.existsByMentorIdAndOrganizationIdAndStatusIn(mentor.getId(),
				organization.getId(), LIVE_REQUESTS)
				|| mentorshipRepository.existsByMentorIdAndOrganizationId(mentor.getId(), organization.getId());
	}

	/**
	 * The other way round, a startup only sees a mentor who took them on: an accepted request or a mentorship
	 * that has not ended. Sending a request alone does not open a mentor's e-mail.
	 */
	private boolean theirMentor(AppUser member, AppUser mentor) {
		Organization organization = member.getOrganization();
		if (!mentor.has(UserRole.MENTOR) || organization == null) {
			return false;
		}
		return mentorshipRequestRepository.existsByMentorIdAndOrganizationIdAndStatusIn(mentor.getId(),
				organization.getId(), Set.of(MentorshipRequestStatus.ACCEPTED))
				|| mentorshipRepository.existsByMentorIdAndOrganizationIdAndStatusIn(mentor.getId(),
						organization.getId(), ONGOING_MENTORSHIPS);
	}

	/** Programs the user is in now: their own, their current team's, and the mentor pools that accepted them. */
	private Set<UUID> memberPrograms(AppUser user) {
		Set<UUID> ids = new LinkedHashSet<>();
		if (user.getProgramId() != null) {
			ids.add(user.getProgramId());
		}
		if (user.getOrganization() != null) {
			ids.addAll(programsOfStartup(user.getOrganization().getId()));
		}
		if (user.has(UserRole.MENTOR)) {
			pools(user).stream()
					.filter(row -> row.getStatus() == ProgramMentorStatus.ACCEPTED)
					.map(ProgramMentor::getProgramId)
					.forEach(ids::add);
		}
		return ids;
	}

	/**
	 * Team history's reach (every startup the person was in) and the mentor's own requests to join a pool. A
	 * coordinator's open invite does not count: any coordinator can send one to any mentor.
	 */
	private boolean coordinatesProgramOf(AppUser coordinator, AppUser person) {
		if (!coordinator.has(UserRole.COORDINATOR) || person.has(UserRole.ADMIN)
				|| person.has(UserRole.COORDINATOR)) {
			return false;
		}
		Set<UUID> ids = memberPrograms(person);
		for (TeamMembership stay : teamMembershipRepository.findByUserIdOrderByJoinedAtDesc(person.getId())) {
			ids.addAll(programsOfStartup(stay.getOrganization().getId()));
		}
		if (person.has(UserRole.MENTOR)) {
			pools(person).stream()
					.filter(row -> row.getStatus() == ProgramMentorStatus.PENDING
							&& row.getInvitedBy() == ProgramMentorInvitedBy.MENTOR)
					.map(ProgramMentor::getProgramId)
					.forEach(ids::add);
		}
		return programs(ids).stream()
				.filter(program -> program.getProgramType() == ProgramType.STARTUP_MENTORING)
				.anyMatch(program -> ProgramCoordination.coordinates(program, coordinator.getId(),
						programCoordinatorRepository));
	}

	/**
	 * The program page names the people who run it, so its members may open them; an admin who only created the
	 * program is not one of them once it has coordinators.
	 */
	private boolean coordinatesAnyOf(AppUser person, Set<UUID> programIds) {
		return ProgramCoordination.runners(programs(programIds), programCoordinatorRepository, appUserRepository)
				.values().stream()
				.anyMatch(runners -> runners.stream().anyMatch(runner -> runner.getId().equals(person.getId())));
	}

	private List<Program> programs(Set<UUID> ids) {
		return ids.isEmpty() ? List.of() : programRepository.findAllById(ids);
	}

	private List<UUID> programsOfStartup(UUID organizationId) {
		return programStartupRepository.findByOrganizationIdOrderByCreatedAtAsc(organizationId).stream()
				.map(ProgramStartup::getProgramId)
				.toList();
	}

	private Set<UUID> acceptedPools(AppUser mentor) {
		Set<UUID> ids = new LinkedHashSet<>();
		pools(mentor).stream()
				.filter(row -> row.getStatus() == ProgramMentorStatus.ACCEPTED)
				.map(ProgramMentor::getProgramId)
				.forEach(ids::add);
		return ids;
	}

	private List<ProgramMentor> pools(AppUser mentor) {
		return programMentorRepository.findByMentorIdOrderByCreatedAtAsc(mentor.getId());
	}
}
