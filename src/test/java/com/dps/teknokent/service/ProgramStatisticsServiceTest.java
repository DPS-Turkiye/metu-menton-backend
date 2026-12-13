package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramParticipantRole;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.MentorLoad;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.RequestCounts;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.SessionCounts;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.InstitutionPerson;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.InstitutionPersonRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.util.MeetingSlotTimes;

@ExtendWith(MockitoExtension.class)
class ProgramStatisticsServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-11T09:00:00Z");

	@Mock
	private ProgramReportService programReportService;
	@Mock
	private AppUserRepository appUserRepository;
	@Mock
	private ProgramMentorRepository programMentorRepository;
	@Mock
	private MentorProfileRepository mentorProfileRepository;
	@Mock
	private InstitutionPersonRepository institutionPersonRepository;
	@Mock
	private MentorshipRequestRepository mentorshipRequestRepository;
	@Mock
	private MentorshipRepository mentorshipRepository;
	@Mock
	private MeetingRepository meetingRepository;

	private ProgramStatisticsService service;

	@BeforeEach
	void setUp() {
		service = new ProgramStatisticsService(
				programReportService,
				appUserRepository,
				programMentorRepository,
				mentorProfileRepository,
				institutionPersonRepository,
				mentorshipRequestRepository,
				mentorshipRepository,
				meetingRepository,
				Clock.fixed(NOW, ZoneOffset.UTC));
	}

	@Test
	void returnsEmptySummaryWhenProgramHasNoEnrolledParticipants() {
		UUID actorId = UUID.randomUUID();
		Program program = program();
		when(programReportService.requireNamedReportReader(actorId, program.getId())).thenReturn(program);
		when(programMentorRepository.findByProgramIdOrderByCreatedAtAsc(program.getId())).thenReturn(List.of());
		when(appUserRepository.findByProgramIdAndPermissionAndStatusOrderByCreatedAtAsc(
				program.getId(), UserRole.MENTEE, UserAccountStatus.APPROVED)).thenReturn(List.of());

		var response = service.statistics(actorId, program.getId());

		assertThat(response.programId()).isEqualTo(program.getId());
		assertThat(response.participants()).isEmpty();
		assertThat(response.summary().totalParticipants()).isZero();
		assertThat(response.summary().sessionsHeld()).isZero();
		verifyNoInteractions(mentorshipRequestRepository, meetingRepository);
	}

	@Test
	void refusesCallersWithoutProgramAccessBeforeQueryingData() {
		UUID actorId = UUID.randomUUID();
		UUID programId = UUID.randomUUID();
		when(programReportService.requireNamedReportReader(actorId, programId))
				.thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Forbidden"));

		assertThatThrownBy(() -> service.statistics(actorId, programId))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
		verifyNoInteractions(appUserRepository, mentorshipRequestRepository, meetingRepository);
	}

	@Test
	void computesZeroActivityActiveRequestsSessionsMinutesLastSessionAndMentorLoad() {
		UUID actorId = UUID.randomUUID();
		Program program = program();

		Organization orgIdle = personalOrg("Idle Student");
		AppUser idleStudent = student("Idle Student", "idle@example.invalid", program.getId(), orgIdle);

		Organization orgActive = personalOrg("Active Student");
		AppUser activeStudent = student("Active Student", "active@example.invalid", program.getId(), orgActive);

		Organization orgMentor = personalOrg("Peer Mentor");
		AppUser peerMentor = student("Peer Mentor", "mentor@example.invalid", program.getId(), orgMentor);
		peerMentor.grant(UserRole.MENTOR, PermissionSource.BADGE, NOW);

		Organization orgExtraMentee = personalOrg("Extra Mentee");
		ProgramMentor acceptedMentor = new ProgramMentor();
		acceptedMentor.setProgramId(program.getId());
		acceptedMentor.setMentorId(peerMentor.getId());
		acceptedMentor.setStatus(ProgramMentorStatus.ACCEPTED);

		MentorProfile mentorProfile = MentorProfile.blankFor(peerMentor, 1);
		mentorProfile.setId(peerMentor.getId());
		mentorProfile.setMenteeCapacity(4);
		mentorProfile.setAcceptingRequests(false);
		mentorProfile.setDepartment("Computer Engineering");

		InstitutionPerson activeDept = new InstitutionPerson();
		activeDept.setId(UUID.randomUUID());
		activeDept.setUser(activeStudent);
		activeDept.setDepartmentName("Physics");
		activeDept.setSyncedAt(NOW);

		MentorshipRequest acceptedReq = request(activeStudent, orgActive, peerMentor, MentorshipRequestStatus.ACCEPTED);
		MentorshipRequest endedReq = request(activeStudent, orgActive, peerMentor, MentorshipRequestStatus.CANCELLED);
		MentorshipRequest declinedReq = request(activeStudent, orgActive, peerMentor, MentorshipRequestStatus.DECLINED);
		MentorshipRequest openReq = request(activeStudent, orgActive, peerMentor,
				MentorshipRequestStatus.COUNTER_PROPOSED);
		MentorshipRequest withdrawnReq = request(activeStudent, orgActive, peerMentor,
				MentorshipRequestStatus.WITHDRAWN);
		// Someone who has left the program: no row, but the request stays in the program totals.
		Organization orgLeft = personalOrg("Left Student");
		AppUser leftStudent = student("Left Student", "left@example.invalid", null, orgLeft);
		MentorshipRequest leftReq = request(leftStudent, orgLeft, peerMentor, MentorshipRequestStatus.DECLINED);

		// Ongoing mentorship for same org (must not double-count activeMentees) + another org (makes activeMentees=2).
		Mentorship sameOrgMentorship = mentorship(peerMentor, orgActive, program, MentorshipStatus.ACTIVE);
		Mentorship secondOrgMentorship = mentorship(peerMentor, orgExtraMentee, program, MentorshipStatus.PLANNED);

		Instant earlier = LocalDate.of(2026, 12, 2).atTime(10, 0).atZone(MeetingSlotTimes.APP_ZONE).toInstant();
		Instant latest = LocalDate.of(2026, 12, 9).atTime(14, 30).atZone(MeetingSlotTimes.APP_ZONE).toInstant();
		Instant upcoming = LocalDate.of(2026, 12, 18).atTime(11, 0).atZone(MeetingSlotTimes.APP_ZONE).toInstant();

		// Group slot at 'earlier': 2 rows for the same mentor at the same start time -> counts once for mentor &
		// summary.
		Meeting heldGroup1 = heldMeeting(peerMentor, orgActive, acceptedReq, earlier, 45);
		Meeting heldGroup2 = heldMeeting(peerMentor, orgExtraMentee, null, earlier, 60);
		Meeting heldLatest = heldMeeting(peerMentor, orgActive, acceptedReq, latest, 30);
		Meeting scheduled = scheduledMeeting(peerMentor, orgActive, acceptedReq, upcoming, 45);
		// Its time has passed and the mentor never confirmed it: no longer planned, and not held.
		Meeting neverConfirmed = scheduledMeeting(peerMentor, orgActive, acceptedReq,
				latest.minus(Duration.ofDays(2)), 45);
		Meeting cancelled = cancelledMeeting(peerMentor, orgActive, acceptedReq,
				earlier.minus(Duration.ofDays(1)), 45);

		Set<UUID> teams = Set.of(orgIdle.getId(), orgActive.getId(), orgMentor.getId(), orgExtraMentee.getId());
		List<Meeting> allMeetings = List.of(heldGroup1, heldGroup2, heldLatest, scheduled, neverConfirmed, cancelled);

		when(programReportService.requireNamedReportReader(actorId, program.getId())).thenReturn(program);
		when(programMentorRepository.findByProgramIdOrderByCreatedAtAsc(program.getId()))
				.thenReturn(List.of(acceptedMentor));
		when(appUserRepository.findByProgramIdAndPermissionAndStatusOrderByCreatedAtAsc(
				program.getId(), UserRole.MENTEE, UserAccountStatus.APPROVED))
				.thenReturn(List.of(idleStudent, activeStudent, peerMentor));
		when(mentorProfileRepository.findAllById(any())).thenReturn(List.of(mentorProfile));
		when(institutionPersonRepository.findByUserIdIn(any())).thenReturn(List.of(activeDept));
		when(mentorshipRequestRepository.findByProgramId(program.getId()))
				.thenReturn(List.of(acceptedReq, endedReq, declinedReq, openReq, withdrawnReq, leftReq));
		when(mentorshipRepository.findByProgramId(program.getId()))
				.thenReturn(List.of(sameOrgMentorship, secondOrgMentorship));
		when(programReportService.teamsOf(program)).thenReturn(teams);
		when(programReportService.withFormerTeams(eq(program), any())).thenReturn(teams);
		when(meetingRepository.findWithParticipantsByOrganizationIdIn(teams)).thenReturn(allMeetings);
		when(programReportService.heldHere(eq(program), any(), eq(teams), eq(allMeetings))).thenReturn(allMeetings);

		var response = service.statistics(actorId, program.getId());

		assertThat(response.summary().totalParticipants()).isEqualTo(3);
		assertThat(response.summary().studentCount()).isEqualTo(2);
		assertThat(response.summary().peerMentorCount()).isEqualTo(1);
		assertThat(response.summary().requestsSent()).isEqualTo(6);
		assertThat(response.summary().requestsAccepted()).isEqualTo(2);
		assertThat(response.summary().requestsDeclined()).isEqualTo(2);
		assertThat(response.summary().requestsOpen()).isEqualTo(1);
		assertThat(response.summary().sessionsScheduled()).isEqualTo(1);
		assertThat(response.summary().sessionsHeld()).isEqualTo(2);
		assertThat(response.summary().sessionsCancelled()).isEqualTo(1);
		assertThat(response.summary().totalMinutes()).isEqualTo(90);

		assertThat(response.participants()).extracting(row -> row.fullName())
				.containsExactly("Active Student", "Idle Student", "Peer Mentor");

		var activeRow = response.participants().get(0);
		assertThat(activeRow.role()).isEqualTo(ProgramParticipantRole.STUDENT);
		assertThat(activeRow.department()).isEqualTo("Physics");
		// ACCEPTED + CANCELLED count in accepted; WITHDRAWN counts only in sent.
		assertThat(activeRow.requests()).isEqualTo(new RequestCounts(5, 2, 1, 1));
		assertThat(activeRow.sessions()).isEqualTo(new SessionCounts(1, 2, 1, 75));
		assertThat(activeRow.lastSessionAt()).isEqualTo(latest);
		assertThat(activeRow.mentorLoad()).isNull();

		var idleRow = response.participants().get(1);
		assertThat(idleRow.role()).isEqualTo(ProgramParticipantRole.STUDENT);
		assertThat(idleRow.requests()).isEqualTo(new RequestCounts(0, 0, 0, 0));
		assertThat(idleRow.sessions()).isEqualTo(new SessionCounts(0, 0, 0, 0));
		assertThat(idleRow.lastSessionAt()).isNull();
		assertThat(idleRow.mentorLoad()).isNull();

		var mentorRow = response.participants().get(2);
		assertThat(mentorRow.role()).isEqualTo(ProgramParticipantRole.PEER_MENTOR);
		assertThat(mentorRow.department()).isEqualTo("Computer Engineering");
		assertThat(mentorRow.requests()).isEqualTo(new RequestCounts(0, 0, 0, 0));
		// Group session at 'earlier' takes max(45, 60) = 60, plus 30 at 'latest' = 90 across 2 held slots.
		assertThat(mentorRow.sessions()).isEqualTo(new SessionCounts(1, 2, 1, 90));
		assertThat(mentorRow.lastSessionAt()).isEqualTo(latest);
		assertThat(mentorRow.mentorLoad()).isEqualTo(new MentorLoad(2, 4, 1, false));
	}

	@Test
	void todayUsesIstanbulTimeZone() {
		var nearMidnight = new ProgramStatisticsService(
				programReportService, appUserRepository, programMentorRepository, mentorProfileRepository,
				institutionPersonRepository, mentorshipRequestRepository, mentorshipRepository, meetingRepository,
				Clock.fixed(Instant.parse("2026-12-11T22:30:00Z"), ZoneOffset.UTC));

		assertThat(nearMidnight.today()).isEqualTo(LocalDate.of(2026, 12, 12));
	}

	@Test
	void includesApprovedAcceptedMentorsOutsideMenteeListExcludesUnapprovedAndSortsInTurkishOrder() {
		UUID actorId = UUID.randomUUID();
		Program program = program();

		AppUser can = student("Can Alpha", "can@example.invalid", program.getId(), personalOrg("Can Alpha"));
		AppUser cetin = student("Çetin Alpha", "cetin@example.invalid", program.getId(), personalOrg("Çetin Alpha"));
		AppUser isik = student("Işık Alpha", "isik@example.invalid", program.getId(), personalOrg("Işık Alpha"));
		AppUser irem = student("İrem Alpha", "irem@example.invalid", program.getId(), personalOrg("İrem Alpha"));

		AppUser externalMentor = new AppUser();
		externalMentor.setId(UUID.randomUUID());
		externalMentor.setFullName("Deniz Mentor");
		externalMentor.setEmail("deniz@example.invalid");
		externalMentor.setRole(UserRole.MENTOR);
		externalMentor.setStatus(UserAccountStatus.APPROVED);

		AppUser pendingMentor = new AppUser();
		pendingMentor.setId(UUID.randomUUID());
		pendingMentor.setFullName("Pending Mentor");
		pendingMentor.setEmail("pending@example.invalid");
		pendingMentor.setRole(UserRole.MENTOR);
		pendingMentor.setStatus(UserAccountStatus.PENDING);

		ProgramMentor acceptedExternal = new ProgramMentor();
		acceptedExternal.setProgramId(program.getId());
		acceptedExternal.setMentorId(externalMentor.getId());
		acceptedExternal.setStatus(ProgramMentorStatus.ACCEPTED);

		ProgramMentor acceptedPending = new ProgramMentor();
		acceptedPending.setProgramId(program.getId());
		acceptedPending.setMentorId(pendingMentor.getId());
		acceptedPending.setStatus(ProgramMentorStatus.ACCEPTED);

		InstitutionPerson olderDept = new InstitutionPerson();
		olderDept.setId(UUID.randomUUID());
		olderDept.setUser(can);
		olderDept.setDepartmentName("Old Dept");
		olderDept.setSyncedAt(NOW.minus(Duration.ofDays(10)));

		InstitutionPerson newerDept = new InstitutionPerson();
		newerDept.setId(UUID.randomUUID());
		newerDept.setUser(can);
		newerDept.setDepartmentName("New Dept");
		newerDept.setSyncedAt(NOW);

		when(programReportService.requireNamedReportReader(actorId, program.getId())).thenReturn(program);
		when(programMentorRepository.findByProgramIdOrderByCreatedAtAsc(program.getId()))
				.thenReturn(List.of(acceptedExternal, acceptedPending));
		when(appUserRepository.findByProgramIdAndPermissionAndStatusOrderByCreatedAtAsc(
				program.getId(), UserRole.MENTEE, UserAccountStatus.APPROVED))
				.thenReturn(List.of(irem, isik, cetin, can));
		when(appUserRepository.findAllById(List.of(externalMentor.getId(), pendingMentor.getId())))
				.thenReturn(List.of(externalMentor, pendingMentor));
		when(mentorProfileRepository.findAllById(any())).thenReturn(List.of());
		when(institutionPersonRepository.findByUserIdIn(any())).thenReturn(List.of(olderDept, newerDept));
		when(mentorshipRepository.findByProgramId(program.getId())).thenReturn(List.of());
		when(mentorshipRequestRepository.findByProgramId(program.getId())).thenReturn(List.of());
		when(programReportService.teamsOf(program)).thenReturn(Set.of());
		when(programReportService.withFormerTeams(eq(program), any())).thenReturn(Set.of());

		var response = service.statistics(actorId, program.getId());

		assertThat(response.participants()).extracting(row -> row.fullName())
				.containsExactly("Can Alpha", "Çetin Alpha", "Deniz Mentor", "Işık Alpha", "İrem Alpha");
		assertThat(response.participants().get(0).department()).isEqualTo("New Dept");
		var mentorRow = response.participants().get(2);
		assertThat(mentorRow.role()).isEqualTo(ProgramParticipantRole.PEER_MENTOR);
		assertThat(mentorRow.mentorLoad()).isEqualTo(new MentorLoad(0, null, 0, true));
	}

	@Test
	void summarizeSessionsHandlesMixedConfirmationsCompletedWithoutConfirmationAndCancelledWithConfirmation() {
		AppUser mentor = new AppUser();
		mentor.setId(UUID.randomUUID());
		Organization orgA = personalOrg("A");
		Organization orgB = personalOrg("B");

		Instant slot1 = Instant.parse("2026-12-01T08:00:00Z");
		Instant slot2 = Instant.parse("2026-12-02T08:00:00Z");
		Instant slot3 = Instant.parse("2026-12-03T08:00:00Z");
		Instant now = Instant.parse("2026-12-04T08:00:00Z");
		Instant ahead = Instant.parse("2026-12-05T08:00:00Z");

		// Mixed confirmation on same slot1: held wins, must not also count as scheduled.
		Meeting confirmedScheduled = scheduledMeeting(mentor, orgA, null, slot1, 45);
		confirmedScheduled.setHeldConfirmedAt(slot1.plus(Duration.ofHours(1)));
		Meeting unconfirmedGroupMate = scheduledMeeting(mentor, orgB, null, slot1, 45);

		// Completed without heldConfirmedAt: counts neither as held nor as scheduled.
		Meeting completedUnconfirmed = new Meeting();
		completedUnconfirmed.setId(UUID.randomUUID());
		completedUnconfirmed.setMentor(mentor);
		completedUnconfirmed.setOrganization(orgA);
		completedUnconfirmed.setScheduledAt(slot2);
		completedUnconfirmed.setDurationMinutes(30);
		completedUnconfirmed.setStatus(MeetingStatus.COMPLETED);

		// Cancelled even with heldConfirmedAt set: counts as cancelled, not held. Each cancelled meeting counts,
		// as /cancelled-sessions lists them, so a cancelled group slot is one per team.
		Meeting cancelledAfterConfirm = cancelledMeeting(mentor, orgA, null, slot3, 60);
		cancelledAfterConfirm.setHeldConfirmedAt(slot3.plus(Duration.ofHours(1)));
		Meeting cancelledGroupMate = cancelledMeeting(mentor, orgB, null, slot3, 60);

		// Scheduled means still to come: the one ahead counts, the one whose time passed unconfirmed does not.
		Meeting stillToCome = scheduledMeeting(mentor, orgA, null, ahead, 30);
		Meeting neverConfirmed = scheduledMeeting(mentor, orgA, null, slot2.plus(Duration.ofHours(3)), 30);

		var result = ProgramStatisticsService.summarizeSessions(
				List.of(confirmedScheduled, unconfirmedGroupMate, completedUnconfirmed, cancelledAfterConfirm,
						cancelledGroupMate, stillToCome, neverConfirmed),
				true, now);

		assertThat(result.counts()).isEqualTo(new SessionCounts(1, 1, 2, 45));
		assertThat(result.lastHeldAt()).isEqualTo(slot1);
	}

	private static Program program() {
		Program program = new Program();
		program.setId(UUID.randomUUID());
		return program;
	}

	private static Organization personalOrg(String name) {
		Organization org = new Organization();
		org.setId(UUID.randomUUID());
		org.setName(name);
		org.setPersonal(true);
		return org;
	}

	private static AppUser student(String name, String email, UUID programId, Organization org) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		user.setEmail(email);
		user.setRole(UserRole.MENTEE);
		user.setStatus(UserAccountStatus.APPROVED);
		user.setProgramId(programId);
		user.setOrganization(org);
		return user;
	}

	private static MentorshipRequest request(
			AppUser requester, Organization org, AppUser mentor, MentorshipRequestStatus status) {
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setRequester(requester);
		request.setOrganization(org);
		request.setMentor(mentor);
		request.setStatus(status);
		return request;
	}

	private static Mentorship mentorship(
			AppUser mentor, Organization org, Program program, MentorshipStatus status) {
		Mentorship mentorship = new Mentorship();
		mentorship.setId(UUID.randomUUID());
		mentorship.setMentor(mentor);
		mentorship.setOrganization(org);
		mentorship.setProgram(program);
		mentorship.setStatus(status);
		return mentorship;
	}

	private static Meeting heldMeeting(
			AppUser mentor, Organization org, MentorshipRequest req, Instant at, int minutes) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMentor(mentor);
		meeting.setOrganization(org);
		meeting.setMentorshipRequest(req);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(minutes);
		meeting.setStatus(MeetingStatus.COMPLETED);
		meeting.setHeldConfirmedAt(at.plus(Duration.ofHours(1)));
		return meeting;
	}

	private static Meeting scheduledMeeting(
			AppUser mentor, Organization org, MentorshipRequest req, Instant at, int minutes) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMentor(mentor);
		meeting.setOrganization(org);
		meeting.setMentorshipRequest(req);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(minutes);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		return meeting;
	}

	private static Meeting cancelledMeeting(
			AppUser mentor, Organization org, MentorshipRequest req, Instant at, int minutes) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMentor(mentor);
		meeting.setOrganization(org);
		meeting.setMentorshipRequest(req);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(minutes);
		meeting.setStatus(MeetingStatus.CANCELLED);
		return meeting;
	}
}
