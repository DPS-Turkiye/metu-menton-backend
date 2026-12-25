package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.PeerSessionCancelCategory;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.dto.responses.ProgramCancelledSessionsResponse;
import com.dps.teknokent.dto.responses.ProgramSessionsResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.PeerMeetingReportRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.util.MeetingSlotTimes;

@ExtendWith(MockitoExtension.class)
class ProgramReportServiceTest {

	@Mock
	private CoordinatorProgramService programService;
	@Mock
	private AdminOverviewService adminOverviewService;
	@Mock
	private ProgramStartupRepository programStartupRepository;
	@Mock
	private MeetingRepository meetingRepository;
	@Mock
	private MeetingFeedbackRepository meetingFeedbackRepository;
	@Mock
	private MentorshipRepository mentorshipRepository;
	@Mock
	private MentorshipRequestRepository mentorshipRequestRepository;
	@Mock
	private AppUserRepository appUserRepository;

	// Without a sent report each session counts at its planned length.
	private final PeerMeetingReportRepository reports = mock(PeerMeetingReportRepository.class);
	@Spy
	private SessionMinutes sessionMinutes = new SessionMinutes(reports);

	@InjectMocks
	private ProgramReportService service;

	@Test
	void averagesTheMenteesRatingsPerQuestionAndCountsEachScore() {
		Meeting first = meeting(MeetingStatus.COMPLETED, Instant.now());
		Meeting second = meeting(MeetingStatus.COMPLETED, Instant.now());

		var summary = ProgramReportService.summarize(UUID.randomUUID(), 3, List.of(
				feedback(first, 5, 4, 3, 5),
				feedback(second, 4, 4, 0, 2)));

		assertThat(summary.heldMeetingCount()).isEqualTo(3);
		assertThat(summary.ratedMeetingCount()).isEqualTo(2);
		assertThat(summary.feedbackCount()).isEqualTo(2);
		assertThat(summary.questionAverages()).containsExactly(4.5, 4.0, 3.0, 3.5);
		assertThat(summary.average()).isEqualTo(3.9);
		assertThat(summary.distribution()).containsExactly(0, 1, 1, 3, 2);
	}

	@Test
	void hasNoAveragesBeforeAnyoneRates() {
		var summary = ProgramReportService.summarize(UUID.randomUUID(), 4, List.of());

		assertThat(summary.average()).isNull();
		assertThat(summary.questionAverages()).isEmpty();
		assertThat(summary.distribution()).containsExactly(0, 0, 0, 0, 0);
	}

	@Test
	void countsTheProgramsHeldMeetingsInTheWindowAndAsksForMenteeFeedback() {
		UUID actorId = UUID.randomUUID();
		Program program = new Program();
		program.setId(UUID.randomUUID());
		ProgramStartup startup = new ProgramStartup();
		startup.setProgramId(program.getId());
		startup.setOrganizationId(UUID.randomUUID());
		LocalDate from = LocalDate.now(MeetingSlotTimes.APP_ZONE).minusDays(10);
		Organization team = team(startup.getOrganizationId());
		Meeting held = meeting(MeetingStatus.COMPLETED, Instant.now().minus(Duration.ofDays(2)), team);
		Meeting cancelled = meeting(MeetingStatus.CANCELLED, Instant.now().minus(Duration.ofDays(1)), team);
		when(programService.requireManagedProgram(actorId, program.getId())).thenReturn(program);
		when(programStartupRepository.findByProgramIdOrderByCreatedAtAsc(program.getId())).thenReturn(List.of(startup));
		// Only meetings marked as held are asked for, so an unmarked one or a no-show never reaches the ratings.
		when(meetingRepository
				.findByOrganizationIdInAndHeldConfirmedAtIsNotNullAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(
						eq(Set.of(team.getId())), eq(from.atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant()), any()))
				.thenReturn(List.of(cancelled, held));
		when(meetingFeedbackRepository.findMenteeFeedbackByMeetingIdIn(List.of(held.getId())))
				.thenReturn(List.of(feedback(held, 4, 4, 4, 4)));

		var ratings = service.meetingRatings(actorId, program.getId(), from);

		assertThat(ratings.heldMeetingCount()).isEqualTo(1);
		assertThat(ratings.ratedMeetingCount()).isEqualTo(1);
		assertThat(ratings.average()).isEqualTo(4.0);
	}

	// An admin moved the team to another program: its meetings with this program's mentor still count here, and
	// the ones it has had since with its new program's mentor do not.
	@Test
	void countsAMeetingOfATeamThatLeftOnlyWhenItWasHeldInThisProgram() {
		UUID actorId = UUID.randomUUID();
		Program program = new Program();
		program.setId(UUID.randomUUID());
		Program newProgram = new Program();
		newProgram.setId(UUID.randomUUID());
		Organization moved = team(UUID.randomUUID());
		AppUser oldMentor = mentor();
		AppUser newMentor = mentor();
		Mentorship here = mentorship(oldMentor, moved, program);
		Mentorship there = mentorship(newMentor, moved, newProgram);
		Meeting withOldMentor = meeting(MeetingStatus.COMPLETED, Instant.now().minus(Duration.ofDays(3)), moved);
		withOldMentor.setMentor(oldMentor);
		Meeting withNewMentor = meeting(MeetingStatus.COMPLETED, Instant.now().minus(Duration.ofDays(1)), moved);
		withNewMentor.setMentor(newMentor);
		when(programService.requireManagedProgram(actorId, program.getId())).thenReturn(program);
		when(programStartupRepository.findByProgramIdOrderByCreatedAtAsc(program.getId())).thenReturn(List.of());
		when(mentorshipRepository.findTeamsWithMentorshipIn(List.of(program.getId())))
				.thenReturn(List.of(new MentorshipRepository.ProgramTeam() {
					@Override
					public UUID getProgramId() {
						return program.getId();
					}

					@Override
					public UUID getOrganizationId() {
						return moved.getId();
					}
				}));
		when(mentorshipRepository.findByOrganizationIdIn(Set.of(moved.getId()))).thenReturn(List.of(here, there));
		when(meetingRepository
				.findByOrganizationIdInAndHeldConfirmedAtIsNotNullAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(
						eq(Set.of(moved.getId())), eq(Instant.EPOCH), any()))
				.thenReturn(List.of(withNewMentor, withOldMentor));
		when(meetingFeedbackRepository.findMenteeFeedbackByMeetingIdIn(List.of(withOldMentor.getId())))
				.thenReturn(List.of());

		var ratings = service.meetingRatings(actorId, program.getId(), null);

		assertThat(ratings.heldMeetingCount()).isEqualTo(1);
	}

	@Test
	void aCoordinatorCannotReadAnotherCoordinatorsProgram() {
		UUID actorId = UUID.randomUUID();
		UUID programId = UUID.randomUUID();
		when(programService.requireManagedProgram(actorId, programId))
				.thenThrow(new InvalidRequestException("Only the program coordinator can change this program."));

		assertThatThrownBy(() -> service.meetingRatings(actorId, programId, null))
				.isInstanceOf(InvalidRequestException.class);
		verifyNoInteractions(meetingFeedbackRepository);
	}

	@Test
	void whoRatedWhomRefusesAnyoneTheReportRefusesWithA403() {
		UUID actorId = UUID.randomUUID();
		UUID programId = UUID.randomUUID();
		when(programService.requireManagedProgram(actorId, programId))
				.thenThrow(new InvalidRequestException("Only the program coordinator can change this program."));

		assertThatThrownBy(() -> service.meetingFeedback(actorId, programId, null, 0, 20))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
		verifyNoInteractions(meetingFeedbackRepository, meetingRepository);
	}

	@Test
	void whoRatedWhomCapsThePageSizeAndAsksNewestMeetingFirst() {
		UUID actorId = UUID.randomUUID();
		Program program = new Program();
		program.setId(UUID.randomUUID());
		ProgramStartup startup = new ProgramStartup();
		startup.setProgramId(program.getId());
		startup.setOrganizationId(UUID.randomUUID());
		Meeting held = meeting(
				MeetingStatus.COMPLETED, Instant.now().minus(Duration.ofDays(1)), team(startup.getOrganizationId()));
		when(programService.requireManagedProgram(actorId, program.getId())).thenReturn(program);
		when(programStartupRepository.findByProgramIdOrderByCreatedAtAsc(program.getId())).thenReturn(List.of(startup));
		when(meetingRepository
				.findByOrganizationIdInAndHeldConfirmedAtIsNotNullAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(
						eq(Set.of(startup.getOrganizationId())), eq(Instant.EPOCH), any()))
				.thenReturn(List.of(held));
		when(meetingFeedbackRepository.findByMeetingIdIn(any(), any())).thenReturn(Page.empty());

		service.meetingFeedback(actorId, program.getId(), null, -3, 500);
		service.meetingFeedback(actorId, program.getId(), null, Integer.MAX_VALUE, 20);

		verify(meetingFeedbackRepository).findByMeetingIdIn(eq(List.of(held.getId())),
				argThat((Pageable pageable) -> pageable.getPageNumber() == 0
						&& pageable.getPageSize() == ProgramReportService.MAX_FEEDBACK_PAGE_SIZE
						&& pageable.getSort().getOrderFor("meeting.scheduledAt").isDescending()));
		verify(meetingFeedbackRepository).findByMeetingIdIn(any(),
				argThat((Pageable pageable) -> pageable.getPageNumber() == ProgramReportService.MAX_FEEDBACK_PAGE));
	}

	@Test
	void sessionsCountAGroupSessionOnceForTheMentorAndOncePerTeam() {
		UUID actorId = UUID.randomUUID();
		Program program = new Program();
		program.setId(UUID.randomUUID());
		Organization ayse = organization("Ayşe Yılmaz");
		Organization can = organization("Can Demir");
		AppUser mentor = user("Zeynep Mentor", "zeynep@example.edu.tr", null);
		LocalDate from = LocalDate.of(2026, 11, 1);
		LocalDate to = LocalDate.of(2026, 11, 30);
		Instant monday = LocalDate.of(2026, 11, 2).atTime(10, 0).atZone(MeetingSlotTimes.APP_ZONE).toInstant();
		Instant tuesday = monday.plus(Duration.ofDays(1));
		Meeting groupAyse = held(mentor, ayse, monday, 60, MeetingStatus.SCHEDULED);
		Meeting groupCan = held(mentor, can, monday, 60, MeetingStatus.COMPLETED);
		Meeting oneToOne = held(mentor, ayse, tuesday, 30, MeetingStatus.SCHEDULED);
		Meeting cancelledLater = held(mentor, can, tuesday, 45, MeetingStatus.CANCELLED);
		when(programService.requireManagedProgram(actorId, program.getId())).thenReturn(program);
		when(programStartupRepository.findByProgramIdOrderByCreatedAtAsc(program.getId()))
				.thenReturn(List.of(startup(program, ayse), startup(program, can)));
		when(meetingRepository
				.findByOrganizationIdInAndHeldConfirmedAtIsNotNullAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(
						any(),
						eq(from.atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant()),
						eq(LocalDate.of(2026, 12, 1).atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant())))
				.thenReturn(List.of(groupAyse, groupCan, oneToOne, cancelledLater));
		when(appUserRepository.findByOrganizationIdInOrderByFullNameAsc(any())).thenReturn(List.of(
				user("Ayşe Yılmaz", "ayse@example.edu.tr", ayse),
				user("Can Demir", "can@example.edu.tr", can)));

		var report = service.sessions(actorId, program.getId(), from, to);

		assertThat(report.mentors()).containsExactly(new ProgramSessionsResponse.Row(
				mentor.getId(), "Zeynep Mentor", "zeynep@example.edu.tr", 2, 90, 2));
		assertThat(report.students()).containsExactly(
				new ProgramSessionsResponse.Row(ayse.getId(), "Ayşe Yılmaz", "ayse@example.edu.tr", 2, 90, 2),
				new ProgramSessionsResponse.Row(can.getId(), "Can Demir", "can@example.edu.tr", 1, 60, 1));
	}

	@Test
	void sessionsCountAPeerMentoringStudentsPersonalTeamWithTheirOwnProgram() {
		UUID actorId = UUID.randomUUID();
		Program program = new Program();
		program.setId(UUID.randomUUID());
		Organization personal = organization("Mehmet Kaya");
		personal.setPersonal(true);
		AppUser student = user("Mehmet Kaya", "mehmet@odtu-dev.invalid", personal);
		student.setProgramId(program.getId());
		AppUser peerMentor = user("Zeynep Demir", "zeynep@odtu-dev.invalid", null);
		LocalDate from = LocalDate.of(2026, 11, 1);
		LocalDate to = LocalDate.of(2026, 11, 30);
		Instant monday = LocalDate.of(2026, 11, 2).atTime(10, 0).atZone(MeetingSlotTimes.APP_ZONE).toInstant();
		Meeting session = held(peerMentor, personal, monday, 45, MeetingStatus.SCHEDULED);
		when(programService.requireManagedProgram(actorId, program.getId())).thenReturn(program);
		when(programStartupRepository.findByProgramIdOrderByCreatedAtAsc(program.getId())).thenReturn(List.of());
		when(appUserRepository.findPersonalTeamStudentsOfProgram(program.getId())).thenReturn(List.of(student));
		when(meetingRepository
				.findByOrganizationIdInAndHeldConfirmedAtIsNotNullAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(
						eq(java.util.Set.of(personal.getId())), any(), any()))
				.thenReturn(List.of(session));
		when(appUserRepository.findByOrganizationIdInOrderByFullNameAsc(any())).thenReturn(List.of(student));

		var report = service.sessions(actorId, program.getId(), from, to);

		assertThat(report.mentors()).containsExactly(new ProgramSessionsResponse.Row(
				peerMentor.getId(), "Zeynep Demir", "zeynep@odtu-dev.invalid", 1, 45, 1));
		assertThat(report.students()).containsExactly(new ProgramSessionsResponse.Row(
				personal.getId(), "Mehmet Kaya", "mehmet@odtu-dev.invalid", 1, 45, 1));
	}

	@Test
	void sessionsRefuseARangeThatEndsBeforeItStarts() {
		UUID actorId = UUID.randomUUID();
		Program program = new Program();
		program.setId(UUID.randomUUID());
		when(programService.requireManagedProgram(actorId, program.getId())).thenReturn(program);

		assertThatThrownBy(() -> service.sessions(
				actorId, program.getId(), LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 1)))
				.isInstanceOf(InvalidRequestException.class);
	}

	@Test
	void cancelledSessionsShowWhoCancelledWhenWhyAndWhetherLateWithTheNote() {
		UUID actorId = UUID.randomUUID();
		Program program = new Program();
		program.setId(UUID.randomUUID());
		Organization personal = organization("Mehmet Kaya");
		personal.setPersonal(true);
		AppUser student = user("Mehmet Kaya", "mehmet@odtu-dev.invalid", personal);
		student.setProgramId(program.getId());
		AppUser peerMentor = user("Zeynep Demir", "zeynep@odtu-dev.invalid", null);
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setRequester(student);
		request.setMentor(peerMentor);
		request.setSupportArea(PeerTopicCategory.ACADEMIC_DEVELOPMENT.name());
		Instant start = LocalDate.of(2026, 11, 20).atTime(10, 0).atZone(MeetingSlotTimes.APP_ZONE).toInstant();
		Meeting late = meeting(MeetingStatus.CANCELLED, start, personal);
		late.setMentor(peerMentor);
		late.setMentorshipRequest(request);
		late.setDurationMinutes(45);
		late.cancel(student, start.minus(Duration.ofHours(3)), PeerSessionCancelCategory.EXAM_OR_CLASS, "Vize");
		Meeting erased = meeting(MeetingStatus.CANCELLED, start.minus(Duration.ofDays(5)), personal);
		erased.setMentor(peerMentor);
		erased.setMentorshipRequest(request);
		erased.setDurationMinutes(45);
		when(programService.requireManagedProgram(actorId, program.getId())).thenReturn(program);
		when(programStartupRepository.findByProgramIdOrderByCreatedAtAsc(program.getId())).thenReturn(List.of());
		when(appUserRepository.findPersonalTeamStudentsOfProgram(program.getId())).thenReturn(List.of(student));
		when(meetingRepository
				.findByOrganizationIdInAndStatusAndScheduledAtGreaterThanEqualAndScheduledAtLessThanOrderByScheduledAtDesc(
						eq(java.util.Set.of(personal.getId())), eq(MeetingStatus.CANCELLED),
						eq(LocalDate.of(2026, 11, 1).atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant()),
						eq(LocalDate.of(2026, 12, 1).atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant())))
				.thenReturn(List.of(late, erased));

		var report = service.cancelledSessions(actorId, program.getId(), LocalDate.of(2026, 11, 1),
				LocalDate.of(2026, 11, 30));

		verify(programService).requireAssigned(actorId, program, ProgramFeature.PEER_MENTORING);
		assertThat(report.sessions()).containsExactly(
				new ProgramCancelledSessionsResponse.Row(late.getId(), start, 45, "Zeynep Demir", "Mehmet Kaya",
						start.minus(Duration.ofHours(3)), "Mehmet Kaya", PeerSessionCancelCategory.EXAM_OR_CLASS,
						"Vize", true),
				new ProgramCancelledSessionsResponse.Row(erased.getId(), start.minus(Duration.ofDays(5)), 45,
						"Zeynep Demir", "Mehmet Kaya", null, null, null, null, false));
	}

	@Test
	void cancelledSessionsLeaveOutMeetingsThatAreNotPeerSessions() {
		UUID actorId = UUID.randomUUID();
		Program program = new Program();
		program.setId(UUID.randomUUID());
		Organization personal = organization("Mehmet Kaya");
		personal.setPersonal(true);
		AppUser student = user("Mehmet Kaya", "mehmet@odtu-dev.invalid", personal);
		student.setProgramId(program.getId());
		Instant start = LocalDate.of(2026, 11, 20).atTime(10, 0).atZone(MeetingSlotTimes.APP_ZONE).toInstant();
		Meeting peerSession = meeting(MeetingStatus.CANCELLED, start, personal);
		peerSession.setMentorshipRequest(requestAbout(PeerTopicCategory.ACADEMIC_DEVELOPMENT.name(), student));
		Meeting otherMentoring = meeting(MeetingStatus.CANCELLED, start, personal);
		otherMentoring.setMentorshipRequest(requestAbout("Yatırımcı sunumu", student));
		Meeting withoutARequest = meeting(MeetingStatus.CANCELLED, start, personal);
		when(programService.requireManagedProgram(actorId, program.getId())).thenReturn(program);
		when(programStartupRepository.findByProgramIdOrderByCreatedAtAsc(program.getId())).thenReturn(List.of());
		when(appUserRepository.findPersonalTeamStudentsOfProgram(program.getId())).thenReturn(List.of(student));
		when(meetingRepository
				.findByOrganizationIdInAndStatusAndScheduledAtGreaterThanEqualAndScheduledAtLessThanOrderByScheduledAtDesc(
						any(), eq(MeetingStatus.CANCELLED), any(), any()))
				.thenReturn(List.of(otherMentoring, peerSession, withoutARequest));

		var report = service.cancelledSessions(actorId, program.getId(), LocalDate.of(2026, 11, 1),
				LocalDate.of(2026, 11, 30));

		assertThat(report.sessions()).extracting(ProgramCancelledSessionsResponse.Row::meetingId)
				.containsExactly(peerSession.getId());
	}

	@Test
	void cancelledSessionsAreClosedToAnyoneTheProgramReportIsClosedTo() {
		UUID actorId = UUID.randomUUID();
		UUID programId = UUID.randomUUID();
		when(programService.requireManagedProgram(actorId, programId))
				.thenThrow(new InvalidRequestException("Only the program coordinator can change this program."));

		assertThatThrownBy(() -> service.cancelledSessions(actorId, programId, null, null))
				.isInstanceOf(InvalidRequestException.class);
		verifyNoInteractions(meetingRepository);
	}

	@Test
	void cancelledSessionsAreClosedToACoordinatorWhoDoesNotRunPeerMentoring() {
		UUID actorId = UUID.randomUUID();
		Program program = new Program();
		program.setId(UUID.randomUUID());
		when(programService.requireManagedProgram(actorId, program.getId())).thenReturn(program);
		org.mockito.Mockito.doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
				.when(programService).requireAssigned(actorId, program, ProgramFeature.PEER_MENTORING);

		assertThatThrownBy(() -> service.cancelledSessions(actorId, program.getId(), null, null))
				.isInstanceOf(ResponseStatusException.class);
		verifyNoInteractions(meetingRepository);
	}

	private static MentorshipRequest requestAbout(String supportArea, AppUser requester) {
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setRequester(requester);
		request.setSupportArea(supportArea);
		return request;
	}

	private static Organization organization(String name) {
		Organization organization = new Organization();
		organization.setId(UUID.randomUUID());
		organization.setName(name);
		return organization;
	}

	private static AppUser user(String name, String email, Organization organization) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		user.setEmail(email);
		user.setOrganization(organization);
		return user;
	}

	private static ProgramStartup startup(Program program, Organization organization) {
		ProgramStartup startup = new ProgramStartup();
		startup.setProgramId(program.getId());
		startup.setOrganizationId(organization.getId());
		return startup;
	}

	private static Meeting held(AppUser mentor, Organization team, Instant at, int minutes, MeetingStatus status) {
		Meeting meeting = meeting(status, at);
		meeting.setMentor(mentor);
		meeting.setOrganization(team);
		meeting.setDurationMinutes(minutes);
		meeting.setHeldConfirmedAt(at.plus(Duration.ofHours(1)));
		return meeting;
	}

	private static Meeting meeting(MeetingStatus status, Instant scheduledAt) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setStatus(status);
		meeting.setScheduledAt(scheduledAt);
		return meeting;
	}

	private static Meeting meeting(MeetingStatus status, Instant scheduledAt, Organization team) {
		Meeting meeting = meeting(status, scheduledAt);
		meeting.setOrganization(team);
		return meeting;
	}

	private static Organization team(UUID id) {
		Organization team = new Organization();
		team.setId(id);
		return team;
	}

	private static AppUser mentor() {
		AppUser mentor = new AppUser();
		mentor.setId(UUID.randomUUID());
		return mentor;
	}

	private static Mentorship mentorship(AppUser mentor, Organization team, Program program) {
		Mentorship mentorship = new Mentorship();
		mentorship.setId(UUID.randomUUID());
		mentorship.setMentor(mentor);
		mentorship.setOrganization(team);
		mentorship.setProgram(program);
		mentorship.setCreatedAt(Instant.now().minus(Duration.ofDays(20)));
		return mentorship;
	}

	private static MeetingFeedback feedback(Meeting meeting, Integer... ratings) {
		MeetingFeedback feedback = new MeetingFeedback();
		feedback.setMeeting(meeting);
		feedback.getRatings().addAll(List.of(ratings));
		return feedback;
	}
}
