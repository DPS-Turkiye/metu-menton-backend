package com.dps.teknokent.service;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.dto.responses.MentorProgramResponse;
import com.dps.teknokent.dto.responses.MentorRecommendationResult;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.ProgramCoordination;

import lombok.RequiredArgsConstructor;

/**
 * Who gets a mentor's e-mail address in the mentor directory, a mentor's profile, recommendations and alternative
 * mentors: the mentor, approved admins, and the approved coordinators of a program the mentor was accepted into or
 * asked to join. Other mentors and mentees get it as null and reach a mentor through Menton's requests and
 * messages. This is the rule {@code PersonAccessService} uses for /api/users/{id}.
 *
 * <p>
 * A coordinator keeps it for a finished program too, as on that program's own page. The mentor's own e-mail
 * needs no approval check: a pending mentor fills in their profile during onboarding.
 */
@Service
@RequiredArgsConstructor
public class MentorEmailAccess {

	private final DomainLookupService domainLookupService;
	private final ProgramRepository programRepository;
	private final ProgramCoordinatorRepository programCoordinatorRepository;
	private final ProgramMentorRepository programMentorRepository;

	@Transactional(readOnly = true)
	public List<MentorProfileResponse> asSeenBy(UUID actorId, List<MentorProfileResponse> mentors) {
		if (mentors.isEmpty()) {
			return mentors;
		}
		AppUser actor = domainLookupService.requireUser(actorId);
		// A session can outlive an approval being withdrawn, so the status is checked here.
		boolean approved = actor.getStatus() == UserAccountStatus.APPROVED;
		if (approved && actor.has(UserRole.ADMIN)) {
			return mentors;
		}
		Set<UUID> runs = approved && actor.has(UserRole.COORDINATOR)
				? ProgramCoordination.programsOf(actorId, programRepository, programCoordinatorRepository).stream()
						.map(Program::getId)
						.collect(Collectors.toSet())
				: Set.of();
		Set<UUID> askedToJoin = askedToJoin(runs);
		return mentors.stream()
				.map(mentor -> mentor.id().equals(actorId) || inAny(mentor.programs(), runs)
						|| askedToJoin.contains(mentor.id())
								? mentor
								: mentor.withoutEmail())
				.toList();
	}

	@Transactional(readOnly = true)
	public MentorProfileResponse asSeenBy(UUID actorId, MentorProfileResponse mentor) {
		return asSeenBy(actorId, List.of(mentor)).getFirst();
	}

	@Transactional(readOnly = true)
	public MentorRecommendationResult asSeenBy(UUID actorId, MentorRecommendationResult result) {
		return new MentorRecommendationResult(result.matchingMethod(), result.matchingModel(), result.generatedAt(),
				asSeenBy(actorId, result.mentors()));
	}

	// MentorProfileResponse.programs() holds only the pools that accepted the mentor; a pending request to join is
	// read separately in askedToJoin.
	private static boolean inAny(List<MentorProgramResponse> programs, Set<UUID> programIds) {
		return !programIds.isEmpty() && programs.stream().anyMatch(program -> programIds.contains(program.id()));
	}

	// Only a request the mentor sent counts: any coordinator can invite any mentor, so an invite proves nothing.
	private Set<UUID> askedToJoin(Set<UUID> programIds) {
		if (programIds.isEmpty()) {
			return Set.of();
		}
		return programMentorRepository
				.findByProgramIdInAndStatusAndInvitedBy(programIds, ProgramMentorStatus.PENDING,
						ProgramMentorInvitedBy.MENTOR)
				.stream()
				.map(ProgramMentor::getMentorId)
				.collect(Collectors.toSet());
	}
}
