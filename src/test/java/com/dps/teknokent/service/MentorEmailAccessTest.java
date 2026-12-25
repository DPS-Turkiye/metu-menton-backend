package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.dps.teknokent.domain.MentorMatchingMethod;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.dto.responses.MentorProgramResponse;
import com.dps.teknokent.dto.responses.MentorRecommendationResult;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;

@ExtendWith(MockitoExtension.class)
class MentorEmailAccessTest {

	@Mock
	private DomainLookupService domainLookupService;
	@Mock
	private ProgramRepository programRepository;
	@Mock
	private ProgramCoordinatorRepository programCoordinatorRepository;
	@Mock
	private ProgramMentorRepository programMentorRepository;

	@InjectMocks
	private MentorEmailAccess mentorEmailAccess;

	private final UUID buildId = UUID.randomUUID();
	private final UUID exploreId = UUID.randomUUID();
	private final MentorProfileResponse inBuild = mentor("Deniz", buildId, UUID.randomUUID());
	private final MentorProfileResponse inExplore = mentor("Ece", exploreId, UUID.randomUUID());

	@Test
	void aMenteeGetsNoMentorsEmail() {
		AppUser mentee = caller(UserRole.MENTEE, UserAccountStatus.APPROVED);

		assertThat(mentorEmailAccess.asSeenBy(mentee.getId(), List.of(inBuild, inExplore)))
				.extracting(MentorProfileResponse::email)
				.containsOnlyNulls();
	}

	@Test
	void aMentorGetsOnlyTheirOwnEmail() {
		AppUser mentor = caller(UserRole.MENTOR, UserAccountStatus.APPROVED);
		MentorProfileResponse own = mentor("Kendisi", buildId, mentor.getId());

		assertThat(mentorEmailAccess.asSeenBy(mentor.getId(), List.of(own, inBuild)))
				.extracting(MentorProfileResponse::email)
				.containsExactly("kendisi@mentor.test", null);
	}

	@Test
	void anApprovedAdminGetsEveryEmailWithoutLookingUpPrograms() {
		AppUser admin = caller(UserRole.ADMIN, UserAccountStatus.APPROVED);

		assertThat(mentorEmailAccess.asSeenBy(admin.getId(), List.of(inBuild, inExplore)))
				.extracting(MentorProfileResponse::email)
				.containsExactly("deniz@mentor.test", "ece@mentor.test");
		verifyNoInteractions(programRepository, programCoordinatorRepository, programMentorRepository);
	}

	@Test
	void anAdminWhoseApprovalWasWithdrawnGetsNoEmail() {
		AppUser admin = caller(UserRole.ADMIN, UserAccountStatus.REJECTED);

		assertThat(mentorEmailAccess.asSeenBy(admin.getId(), inBuild).email()).isNull();
	}

	@Test
	void aCoordinatorGetsTheEmailsOfTheirProgramsMentorsOnly() {
		AppUser coordinator = caller(UserRole.COORDINATOR, UserAccountStatus.APPROVED);
		when(programRepository.findByCreatedByOrderByCreatedAtDesc(coordinator.getId())).thenReturn(List.of());
		when(programCoordinatorRepository.findByUserId(coordinator.getId()))
				.thenReturn(List.of(coordinatorOf(buildId, coordinator.getId())));
		when(programRepository.findAllById(List.of(buildId))).thenReturn(List.of(program(buildId)));

		assertThat(mentorEmailAccess.asSeenBy(coordinator.getId(), List.of(inBuild, inExplore)))
				.extracting(MentorProfileResponse::email)
				.containsExactly("deniz@mentor.test", null);
	}

	@Test
	void aCoordinatorAlsoGetsTheEmailOfAMentorWhoAskedToJoinTheirProgram() {
		AppUser coordinator = caller(UserRole.COORDINATOR, UserAccountStatus.APPROVED);
		MentorProfileResponse applicant = mentor("Ada", exploreId, UUID.randomUUID());
		when(programRepository.findByCreatedByOrderByCreatedAtDesc(coordinator.getId())).thenReturn(List.of());
		when(programCoordinatorRepository.findByUserId(coordinator.getId()))
				.thenReturn(List.of(coordinatorOf(buildId, coordinator.getId())));
		when(programRepository.findAllById(List.of(buildId))).thenReturn(List.of(program(buildId)));
		when(programMentorRepository.findByProgramIdInAndStatusAndInvitedBy(Set.of(buildId),
				ProgramMentorStatus.PENDING, ProgramMentorInvitedBy.MENTOR))
				.thenReturn(List.of(joinRequest(buildId, applicant.id())));

		assertThat(mentorEmailAccess.asSeenBy(coordinator.getId(), List.of(applicant, inExplore)))
				.extracting(MentorProfileResponse::email)
				.containsExactly("ada@mentor.test", null);
	}

	@Test
	void aCoordinatorWhoseApprovalWasWithdrawnGetsNoEmail() {
		AppUser coordinator = caller(UserRole.COORDINATOR, UserAccountStatus.REJECTED);

		assertThat(mentorEmailAccess.asSeenBy(coordinator.getId(), inBuild).email()).isNull();
		verifyNoInteractions(programRepository, programCoordinatorRepository, programMentorRepository);
	}

	@Test
	void aRecommendationKeepsItsRankingAndLosesTheEmails() {
		AppUser mentee = caller(UserRole.MENTEE, UserAccountStatus.APPROVED);
		Instant generatedAt = Instant.parse("2026-12-04T10:00:00Z");
		MentorRecommendationResult ranked = new MentorRecommendationResult(MentorMatchingMethod.PGVECTOR_SEMANTIC,
				"model", generatedAt, List.of(inExplore, inBuild));

		MentorRecommendationResult seen = mentorEmailAccess.asSeenBy(mentee.getId(), ranked);

		assertThat(seen.matchingMethod()).isEqualTo(MentorMatchingMethod.PGVECTOR_SEMANTIC);
		assertThat(seen.matchingModel()).isEqualTo("model");
		assertThat(seen.generatedAt()).isEqualTo(generatedAt);
		assertThat(seen.mentors()).extracting(MentorProfileResponse::fullName).containsExactly("Ece", "Deniz");
		assertThat(seen.mentors()).extracting(MentorProfileResponse::email).containsOnlyNulls();
	}

	@Test
	void anEmptyListNeedsNoCaller() {
		assertThat(mentorEmailAccess.asSeenBy(UUID.randomUUID(), List.<MentorProfileResponse>of())).isEmpty();
		verifyNoInteractions(domainLookupService);
	}

	private AppUser caller(UserRole role, UserAccountStatus status) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setRole(role);
		user.setStatus(status);
		when(domainLookupService.requireUser(user.getId())).thenReturn(user);
		return user;
	}

	private static MentorProfileResponse mentor(String name, UUID programId, UUID id) {
		return new MentorProfileResponse(id, name, name.toLowerCase(Locale.ROOT) + "@mentor.test", "M", "", "", "",
				"", "", "", "", "", "", "", "", List.of(), List.of(), List.of())
				.withActivity(0, 0,
						List.of(new MentorProgramResponse(programId, "Program", ProgramStatus.ACTIVE, null)));
	}

	private static ProgramCoordinator coordinatorOf(UUID programId, UUID userId) {
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(programId);
		link.setUserId(userId);
		return link;
	}

	private static ProgramMentor joinRequest(UUID programId, UUID mentorId) {
		ProgramMentor request = new ProgramMentor();
		request.setId(UUID.randomUUID());
		request.setProgramId(programId);
		request.setMentorId(mentorId);
		request.setStatus(ProgramMentorStatus.PENDING);
		request.setInvitedBy(ProgramMentorInvitedBy.MENTOR);
		return request;
	}

	private static Program program(UUID id) {
		Program program = new Program();
		program.setId(id);
		program.setName("Build");
		return program;
	}
}
