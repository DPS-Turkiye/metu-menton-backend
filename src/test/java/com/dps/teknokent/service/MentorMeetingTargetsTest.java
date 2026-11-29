package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;

@ExtendWith(MockitoExtension.class)
class MentorMeetingTargetsTest {

	private static final UUID MENTOR = UUID.fromString("00000000-0000-0000-0000-000000000a01");
	private static final UUID OTHER_MENTOR = UUID.fromString("00000000-0000-0000-0000-000000000a02");
	private static final UUID STARTUP = UUID.fromString("00000000-0000-0000-0000-000000000b01");
	private static final UUID PROGRAM = UUID.fromString("00000000-0000-0000-0000-000000000c01");

	@Mock
	private MentorshipRequestRepository mentorshipRequestRepository;
	@Mock
	private MentorshipRepository mentorshipRepository;
	@Mock
	private ProgramMentorRepository programMentorRepository;
	@Mock
	private ProgramStartupRepository programStartupRepository;
	@Mock
	private MenteeProgramService menteeProgramService;

	@InjectMocks
	private MentorMeetingTargets targets;

	@BeforeEach
	void noRelationsByDefault() {
		lenient().when(mentorshipRepository.findActiveForMentorOn(any(), eq(MentorshipStatus.ACTIVE), any()))
				.thenReturn(List.of());
		lenient().when(mentorshipRequestRepository.existsByMentorIdAndOrganizationIdAndStatusIn(any(), any(),
				anyCollection())).thenReturn(false);
		lenient().when(programMentorRepository.findByProgramIdAndMentorId(any(), any())).thenReturn(Optional.empty());
	}

	@Test
	void takesTheStartupFromTheMentorsOwnRequest() {
		MentorshipRequest request = request(MENTOR);
		when(mentorshipRequestRepository.findById(request.getId())).thenReturn(Optional.of(request));

		MentorMeetingTargets.Target target = targets.resolve(MENTOR, request.getId(), null, null);

		assertThat(target.organizationId()).isEqualTo(STARTUP);
		assertThat(target.otherMentorIds()).isEmpty();
	}

	@Test
	void refusesAnotherMentorsRequest() {
		MentorshipRequest request = request(OTHER_MENTOR);
		when(mentorshipRequestRepository.findById(request.getId())).thenReturn(Optional.of(request));

		assertThatThrownBy(() -> targets.resolve(MENTOR, request.getId(), null, null))
				.isInstanceOf(ResourceNotFoundException.class);
	}

	@Test
	void refusesAStartupTheMentorDoesNotMentor() {
		assertThatThrownBy(() -> targets.resolve(MENTOR, null, null, STARTUP))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
	}

	@Test
	void letsAMentorPlanWithAStartupOfARunningRegularMentorship() {
		Mentorship mentorship = new Mentorship();
		mentorship.setOrganization(organization());
		when(mentorshipRepository.findActiveForMentorOn(eq(MENTOR), eq(MentorshipStatus.ACTIVE), any()))
				.thenReturn(List.of(mentorship));

		assertThat(targets.resolve(MENTOR, null, null, STARTUP).organizationId()).isEqualTo(STARTUP);
	}

	@Test
	void letsAMentorPlanWithAStartupOfAnAcceptedRequest() {
		when(mentorshipRequestRepository.existsByMentorIdAndOrganizationIdAndStatusIn(eq(MENTOR), eq(STARTUP),
				anyCollection())).thenReturn(true);

		assertThat(targets.resolve(MENTOR, null, null, STARTUP).organizationId()).isEqualTo(STARTUP);
	}

	@Test
	void refusesAProgramTheMentorHasNotJoined() {
		when(programMentorRepository.findByProgramIdAndMentorId(PROGRAM, MENTOR))
				.thenReturn(Optional.of(membership(MENTOR, ProgramMentorStatus.PENDING)));

		assertThatThrownBy(() -> targets.resolve(MENTOR, null, PROGRAM, STARTUP))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
	}

	@Test
	void refusesAStartupOutsideTheProgram() {
		when(programMentorRepository.findByProgramIdAndMentorId(PROGRAM, MENTOR))
				.thenReturn(Optional.of(membership(MENTOR, ProgramMentorStatus.ACCEPTED)));
		when(programStartupRepository.findByProgramIdAndOrganizationId(PROGRAM, STARTUP))
				.thenReturn(Optional.empty());

		assertThatThrownBy(() -> targets.resolve(MENTOR, null, PROGRAM, STARTUP))
				.isInstanceOf(InvalidRequestException.class);
	}

	@Test
	void aProgramMeetingGoesToEveryOtherAcceptedMentorOfTheProgram() {
		when(programMentorRepository.findByProgramIdAndMentorId(PROGRAM, MENTOR))
				.thenReturn(Optional.of(membership(MENTOR, ProgramMentorStatus.ACCEPTED)));
		when(programStartupRepository.findByProgramIdAndOrganizationId(PROGRAM, STARTUP))
				.thenReturn(Optional.of(new ProgramStartup()));
		when(menteeProgramService.acceptedMentorIds(PROGRAM)).thenReturn(Set.of(MENTOR, OTHER_MENTOR));

		MentorMeetingTargets.Target target = targets.resolve(MENTOR, null, PROGRAM, STARTUP);

		assertThat(target.organizationId()).isEqualTo(STARTUP);
		assertThat(target.otherMentorIds()).containsExactly(OTHER_MENTOR);
	}

	@Test
	void aMeetingNeedsAStartup() {
		assertThatThrownBy(() -> targets.resolve(MENTOR, null, PROGRAM, null))
				.isInstanceOf(InvalidRequestException.class);
	}

	@Test
	void bringsInOnlyAnotherMentorOfASharedProgram() {
		when(programMentorRepository.findByMentorIdAndStatusOrderByCreatedAtDesc(MENTOR,
				ProgramMentorStatus.ACCEPTED)).thenReturn(List.of(membership(MENTOR, ProgramMentorStatus.ACCEPTED)));

		assertThatThrownBy(() -> targets.requireGuestMentor(MENTOR, OTHER_MENTOR))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
		assertThatThrownBy(() -> targets.requireGuestMentor(MENTOR, MENTOR))
				.isInstanceOf(InvalidRequestException.class);

		when(programMentorRepository.findByProgramIdAndMentorId(PROGRAM, OTHER_MENTOR))
				.thenReturn(Optional.of(membership(OTHER_MENTOR, ProgramMentorStatus.ACCEPTED)));
		targets.requireGuestMentor(MENTOR, OTHER_MENTOR);
	}

	private static Organization organization() {
		Organization organization = new Organization();
		organization.setId(STARTUP);
		return organization;
	}

	private static MentorshipRequest request(UUID mentorId) {
		AppUser mentor = new AppUser();
		mentor.setId(mentorId);
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setMentor(mentor);
		request.setOrganization(organization());
		return request;
	}

	private static ProgramMentor membership(UUID mentorId, ProgramMentorStatus status) {
		ProgramMentor membership = new ProgramMentor();
		membership.setProgramId(PROGRAM);
		membership.setMentorId(mentorId);
		membership.setStatus(status);
		return membership;
	}
}
