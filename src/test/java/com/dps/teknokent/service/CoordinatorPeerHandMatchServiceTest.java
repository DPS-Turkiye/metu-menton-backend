package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreatePeerHandMatchRequest;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.InstitutionPersonRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.util.Texts;

class CoordinatorPeerHandMatchServiceTest {

	private final ProgramReportService report = mock(ProgramReportService.class);
	private final MenteeProgramService menteePrograms = mock(MenteeProgramService.class);
	private final ProgramPeerCategoryService categories = mock(ProgramPeerCategoryService.class);
	private final MentorProfileService mentorProfiles = mock(MentorProfileService.class);
	private final MentorProfileRepository mentorProfileRepository = mock(MentorProfileRepository.class);
	private final AppUserRepository users = mock(AppUserRepository.class);
	private final InstitutionPersonRepository people = mock(InstitutionPersonRepository.class);
	private final MentorshipRequestRepository requests = mock(MentorshipRequestRepository.class);
	private final PersonalTeamService personalTeams = mock(PersonalTeamService.class);
	private final MentorSlotHolds holds = mock(MentorSlotHolds.class);
	private final PeerMeetingProposalService proposals = mock(PeerMeetingProposalService.class);
	private final PeerCancellationService cancellations = mock(PeerCancellationService.class);
	private final NotificationService notifications = mock(NotificationService.class);
	private final MailService mail = mock(MailService.class);
	private final CoordinatorPeerHandMatchService service = new CoordinatorPeerHandMatchService(report,
			menteePrograms, categories, mentorProfiles, mentorProfileRepository, users, people, requests,
			personalTeams, holds, proposals, cancellations, notifications, mail);

	private final AppUser coordinator = user(UserRole.COORDINATOR, null);
	private Program program;

	@BeforeEach
	void setUp() {
		program = new Program();
		program.setId(UUID.randomUUID());
		when(users.findById(coordinator.getId())).thenReturn(Optional.of(coordinator));
		when(report.requireNamedReportReader(any(), any())).thenReturn(program);
		when(people.findByUserIdIn(any())).thenReturn(List.of());
	}

	@Test
	void aMatchIsEndedThroughTheGateOfItsOwnProgramWhateverTheCallerSends() {
		MentorshipRequest match = peerMatch(program);

		service.end(coordinator.getId(), match.getId(), "Yanlış eşleşme");

		verify(report).requireNamedReportReader(coordinator.getId(), program.getId());
		verify(cancellations).endAsCoordinator(coordinator, match.getId(), "Yanlış eşleşme");
	}

	@Test
	void aStartupRequestOrAPeerRequestWithoutAProgramIsNotThereToEnd() {
		MentorshipRequest startup = peerMatch(program);
		startup.setSupportArea("Pazarlama");
		MentorshipRequest programless = peerMatch(null);

		assertThatThrownBy(() -> service.end(coordinator.getId(), startup.getId(), null))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> service.end(coordinator.getId(), programless.getId(), null))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> service.end(coordinator.getId(), UUID.randomUUID(), null))
				.isInstanceOf(ResourceNotFoundException.class);
		verifyNoInteractions(report, cancellations);
	}

	@Test
	void aStudentCannotBeMatchedWithThemselvesOrFromAnotherProgramAndNothingIsLocked() {
		AppUser student = user(UserRole.MENTEE, program.getId());
		AppUser elsewhere = user(UserRole.MENTEE, UUID.randomUUID());

		assertThatThrownBy(() -> service.match(coordinator.getId(), request(student, student)))
				.isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> service.match(coordinator.getId(), request(elsewhere, student)))
				.isInstanceOf(InvalidRequestException.class);
		// A coordinator who is also a student of the program can't put themselves on either side.
		assertThatThrownBy(() -> service.match(coordinator.getId(), request(coordinator, student)))
				.hasMessage(Texts.forRequest("error.handMatchSelf"));
		assertThatThrownBy(() -> service.match(coordinator.getId(), request(student, coordinator)))
				.hasMessage(Texts.forRequest("error.handMatchSelf"));
		verify(holds, never()).lockPair(any(), any());
		verify(requests, never()).saveAndFlush(any());
	}

	private CreatePeerHandMatchRequest request(AppUser student, AppUser mentor) {
		return new CreatePeerHandMatchRequest(null, program.getId(), student.getId(), mentor.getId(),
				PeerTopicCategory.CAREER_INTERNSHIP, UUID.randomUUID(), null, false);
	}

	private MentorshipRequest peerMatch(@Nullable Program in) {
		MentorshipRequest match = new MentorshipRequest();
		match.setId(UUID.randomUUID());
		match.setSupportArea(PeerTopicCategory.CAREER_INTERNSHIP.name());
		match.setProgram(in);
		when(requests.findById(match.getId())).thenReturn(Optional.of(match));
		return match;
	}

	private AppUser user(UserRole role, @Nullable UUID programId) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName("Kişi " + role);
		user.setProgramId(programId);
		user.grant(role, PermissionSource.ADMIN, Instant.now());
		when(users.findById(user.getId())).thenReturn(Optional.of(user));
		return user;
	}
}
