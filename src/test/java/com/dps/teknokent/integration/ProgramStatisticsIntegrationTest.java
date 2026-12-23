package com.dps.teknokent.integration;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.PeerSessionCancelCategory;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.PeerMeetingReport;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramCoordinatorFeature;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.PeerMeetingReportRepository;
import com.dps.teknokent.repository.ProgramCoordinatorFeatureRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.MeetingSlotTimes;

/** End-to-end verification of program statistics isolation, counts, mentor load and exports. */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.edition=ODTU")
@Transactional
class ProgramStatisticsIntegrationTest {

	private static final String STATS = "/api/coordinator/programs/{id}/statistics";
	private static final String EXPORT = "/api/coordinator/programs/{id}/statistics/export";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private ProgramRepository programRepository;
	@Autowired
	private ProgramCoordinatorRepository programCoordinatorRepository;
	@Autowired
	private ProgramCoordinatorFeatureRepository programCoordinatorFeatureRepository;
	@Autowired
	private ProgramMentorRepository programMentorRepository;
	@Autowired
	private MentorProfileRepository mentorProfileRepository;
	@Autowired
	private MentorshipRequestRepository mentorshipRequestRepository;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private PeerMeetingReportRepository meetingReportRepository;

	private AppUser admin;
	private AppUser coordA;
	private AppUser coordB;
	private AppUser iskurOnlyCoord;
	private Program programA;
	private Program programB;
	private AppUser idleStudent;
	private AppUser activeStudent;
	private AppUser peerMentor;
	private Instant heldAt;

	@BeforeEach
	void setUp() {
		admin = user("Admin User", UserRole.ADMIN, null, null);
		coordA = user("Coordinator Alpha", UserRole.COORDINATOR, null, null);
		coordB = user("Coordinator Beta", UserRole.COORDINATOR, null, null);
		iskurOnlyCoord = user("Coordinator Iskur", UserRole.COORDINATOR, null, null);

		programA = peerProgram("Semester Alpha", admin);
		programB = peerProgram("Semester Beta", coordB);
		assignCoordinator(programA, coordA, ProgramFeature.PEER_MENTORING);
		assignCoordinator(programA, iskurOnlyCoord, ProgramFeature.ISKUR);

		Organization idleOrg = personalOrg("Student Zero");
		idleStudent = user("Student Zero", UserRole.MENTEE, programA.getId(), idleOrg);

		Organization activeOrg = personalOrg("Student Active");
		activeStudent = user("Student Active", UserRole.MENTEE, programA.getId(), activeOrg);

		Organization mentorOrg = personalOrg("Mentor One");
		peerMentor = user("Mentor One", UserRole.MENTEE, programA.getId(), mentorOrg);
		peerMentor.grant(UserRole.MENTOR, PermissionSource.BADGE, Instant.now());
		peerMentor = userRepository.saveAndFlush(peerMentor);

		ProgramMentor link = new ProgramMentor();
		link.setId(UUID.randomUUID());
		link.setProgramId(programA.getId());
		link.setMentorId(peerMentor.getId());
		link.setStatus(ProgramMentorStatus.ACCEPTED);
		link.setInvitedBy(ProgramMentorInvitedBy.COORDINATOR);
		link.setCreatedAt(Instant.now());
		programMentorRepository.saveAndFlush(link);

		MentorProfile profile = MentorProfile.blankFor(peerMentor, 1);
		profile.setMenteeCapacity(5);
		profile.setDepartment("Industrial Engineering");
		mentorProfileRepository.saveAndFlush(profile);

		MentorshipRequest accepted = saveRequest(programA, activeStudent, activeOrg, peerMentor,
				MentorshipRequestStatus.ACCEPTED);
		// Ended peer mentoring (CANCELLED) stays counted in accepted + sent, but does not count in activeMentees.
		saveRequest(programA, activeStudent, activeOrg, peerMentor, MentorshipRequestStatus.CANCELLED);
		saveRequest(programA, activeStudent, activeOrg, peerMentor, MentorshipRequestStatus.DECLINED);
		saveRequest(programA, activeStudent, activeOrg, peerMentor, MentorshipRequestStatus.PENDING);
		saveRequest(programA, activeStudent, activeOrg, peerMentor, MentorshipRequestStatus.WITHDRAWN);

		heldAt = LocalDate.of(2026, 12, 8).atTime(13, 0).atZone(MeetingSlotTimes.APP_ZONE).toInstant();
		saveMeeting(activeOrg, peerMentor, accepted, heldAt, 45, MeetingStatus.COMPLETED,
				heldAt.plus(Duration.ofHours(1)), false);
		saveMeeting(activeOrg, peerMentor, accepted, Instant.now().plus(Duration.ofDays(7)), 30,
				MeetingStatus.SCHEDULED, null, false);
		// Its time has passed and the mentor never confirmed it: not planned any more, and not held.
		saveMeeting(activeOrg, peerMentor, accepted, heldAt.minus(Duration.ofDays(1)), 30,
				MeetingStatus.SCHEDULED, null, false);
		saveMeeting(activeOrg, peerMentor, accepted, heldAt.minus(Duration.ofDays(2)), 45,
				MeetingStatus.CANCELLED, null, true);

		// Program B student and activity must never leak into Program A.
		Organization otherOrg = personalOrg("Other Student");
		AppUser otherStudent = user("Other Student", UserRole.MENTEE, programB.getId(), otherOrg);
		MentorshipRequest otherAccepted = saveRequest(programB, otherStudent, otherOrg, peerMentor,
				MentorshipRequestStatus.ACCEPTED);
		Instant otherHeldAt = heldAt.plus(Duration.ofDays(1));
		saveMeeting(otherOrg, peerMentor, otherAccepted, otherHeldAt, 60, MeetingStatus.COMPLETED,
				otherHeldAt.plus(Duration.ofHours(1)), false);

		// A student who has left program A: no row, but the request stays in the program totals.
		Organization leftOrg = personalOrg("Student Left");
		AppUser leftStudent = user("Student Left", UserRole.MENTEE, null, leftOrg);
		saveRequest(programA, leftStudent, leftOrg, peerMentor, MentorshipRequestStatus.DECLINED);
	}

	@Test
	void coordinatorReadsOwnProgramStatisticsWithZeroActivityActiveCountsAndMentorLoad() throws Exception {
		mockMvc.perform(get(STATS, programA.getId()).with(signedInAs(coordA)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.programId").value(programA.getId().toString()))
				.andExpect(jsonPath("$.summary.totalParticipants").value(3))
				.andExpect(jsonPath("$.summary.studentCount").value(2))
				.andExpect(jsonPath("$.summary.peerMentorCount").value(1))
				// One more than the rows add up to: the declined request of the student who left.
				.andExpect(jsonPath("$.summary.requestsSent").value(6))
				.andExpect(jsonPath("$.summary.requestsAccepted").value(2))
				.andExpect(jsonPath("$.summary.requestsDeclined").value(2))
				.andExpect(jsonPath("$.summary.requestsOpen").value(1))
				.andExpect(jsonPath("$.summary.sessionsScheduled").value(1))
				.andExpect(jsonPath("$.summary.sessionsHeld").value(1))
				.andExpect(jsonPath("$.summary.sessionsCancelled").value(1))
				.andExpect(jsonPath("$.summary.totalMinutes").value(45))
				// Sorted alphabetically: Mentor One, Student Active, Student Zero
				.andExpect(jsonPath("$.participants[0].fullName").value("Mentor One"))
				.andExpect(jsonPath("$.participants[0].role").value("PEER_MENTOR"))
				.andExpect(jsonPath("$.participants[0].department").value("Industrial Engineering"))
				.andExpect(jsonPath("$.participants[0].sessions.held").value(1))
				.andExpect(jsonPath("$.participants[0].sessions.minutes").value(45))
				.andExpect(jsonPath("$.participants[0].mentorLoad.activeMentees").value(1))
				.andExpect(jsonPath("$.participants[0].mentorLoad.menteeCapacity").value(5))
				.andExpect(jsonPath("$.participants[0].mentorLoad.openIncomingRequests").value(1))
				// Every booking that was not cancelled: held, upcoming and the past unconfirmed one.
				.andExpect(jsonPath("$.participants[0].mentoring.sessionsGiven").value(3))
				.andExpect(jsonPath("$.participants[0].mentoring.sessionsTaken").value(0))
				.andExpect(jsonPath("$.participants[1].mentoring.sessionsTaken").value(3))
				.andExpect(jsonPath("$.participants[1].fullName").value("Student Active"))
				.andExpect(jsonPath("$.participants[1].requests.sent").value(5))
				.andExpect(jsonPath("$.participants[1].requests.accepted").value(2))
				.andExpect(jsonPath("$.participants[1].requests.declined").value(1))
				.andExpect(jsonPath("$.participants[1].requests.open").value(1))
				.andExpect(jsonPath("$.participants[1].sessions.scheduled").value(1))
				.andExpect(jsonPath("$.participants[1].sessions.held").value(1))
				.andExpect(jsonPath("$.participants[1].sessions.cancelled").value(1))
				.andExpect(jsonPath("$.participants[1].sessions.minutes").value(45))
				.andExpect(jsonPath("$.participants[1].lastSessionAt").value(heldAt.toString()))
				.andExpect(jsonPath("$.participants[2].fullName").value("Student Zero"))
				.andExpect(jsonPath("$.participants[2].requests.sent").value(0))
				.andExpect(jsonPath("$.participants[2].sessions.held").value(0))
				.andExpect(jsonPath("$.participants[2].mentoring.sessionsTaken").value(0))
				.andExpect(jsonPath("$.participants[2].lastSessionAt").doesNotExist());
	}

	@Test
	void aSentReportsSessionLengthReplacesThePlannedOneInTheStatisticsAndTheSessionsReport() throws Exception {
		Meeting held = meetingRepository.findByMentorIdAndHeldConfirmedAtIsNotNull(peerMentor.getId()).stream()
				.filter(meeting -> meeting.getScheduledAt().equals(heldAt))
				.findFirst().orElseThrow();
		PeerMeetingReport report = new PeerMeetingReport();
		report.setId(UUID.randomUUID());
		report.setMeetingId(held.getId());
		report.setMentorId(peerMentor.getId());
		report.setMenteeId(activeStudent.getId());
		report.setProgramId(programA.getId());
		report.setActualDurationMinutes(70);
		report.setPreparationMinutes(20);
		report.setFollowUpMinutes(10);
		report.setCreatedAt(heldAt);
		report.submit(heldAt);
		meetingReportRepository.saveAndFlush(report);

		mockMvc.perform(get(STATS, programA.getId()).with(signedInAs(coordA)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.summary.totalMinutes").value(70))
				.andExpect(jsonPath("$.participants[0].sessions.minutes").value(70))
				.andExpect(jsonPath("$.participants[1].sessions.minutes").value(70));
		mockMvc.perform(get("/api/coordinator/programs/{id}/sessions", programA.getId())
				.param("from", "2026-12-01").param("to", "2026-12-31").with(signedInAs(coordA)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.mentors[0].minutes").value(70))
				.andExpect(jsonPath("$.students[0].minutes").value(70));
	}

	@Test
	void anotherProgramsActivityWithTheSameMentorStaysOutOfThisProgram() throws Exception {
		// Program B has a 60-minute held session with program A's mentor; A still shows only its own 45 minutes.
		mockMvc.perform(get(STATS, programA.getId()).with(signedInAs(coordA)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.summary.sessionsHeld").value(1))
				.andExpect(jsonPath("$.summary.totalMinutes").value(45))
				.andExpect(jsonPath("$.participants[0].fullName").value("Mentor One"))
				.andExpect(jsonPath("$.participants[0].sessions.held").value(1))
				.andExpect(jsonPath("$.participants[0].sessions.minutes").value(45))
				.andExpect(jsonPath("$.participants[0].lastSessionAt").value(heldAt.toString()))
				.andExpect(jsonPath("$.participants[0].mentorLoad.activeMentees").value(1));

		mockMvc.perform(get(STATS, programB.getId()).with(signedInAs(admin)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.summary.totalParticipants").value(1))
				.andExpect(jsonPath("$.summary.requestsSent").value(1))
				.andExpect(jsonPath("$.summary.sessionsHeld").value(1))
				.andExpect(jsonPath("$.summary.totalMinutes").value(60))
				.andExpect(jsonPath("$.participants[0].fullName").value("Other Student"))
				.andExpect(jsonPath("$.participants[0].sessions.held").value(1));
	}

	@Test
	void signedOutCallersGet401OnBothEndpoints() throws Exception {
		mockMvc.perform(get(STATS, programA.getId())).andExpect(status().isUnauthorized());
		mockMvc.perform(get(EXPORT, programA.getId())).andExpect(status().isUnauthorized());
	}

	@Test
	void coordinatorOfAnotherProgramGets403EvenWithAForgedActorId() throws Exception {
		mockMvc.perform(get(STATS, programB.getId()).with(signedInAs(coordA)))
				.andExpect(status().isForbidden());
		mockMvc.perform(get(STATS, programB.getId()).param("actorId", admin.getId().toString())
				.with(signedInAs(coordA)))
				.andExpect(status().isForbidden());
		mockMvc.perform(get(EXPORT, programB.getId()).param("format", "CSV").with(signedInAs(coordA)))
				.andExpect(status().isForbidden());
	}

	@Test
	void coordinatorWithoutPeerMentoringGets403() throws Exception {
		mockMvc.perform(get(STATS, programA.getId()).with(signedInAs(iskurOnlyCoord)))
				.andExpect(status().isForbidden());
	}

	@Test
	void studentsAndPeerMentorsGet403() throws Exception {
		mockMvc.perform(get(STATS, programA.getId()).with(signedInAs(activeStudent)))
				.andExpect(status().isForbidden());
		mockMvc.perform(get(STATS, programA.getId()).with(signedInAs(peerMentor)))
				.andExpect(status().isForbidden());
	}

	@Test
	void unknownProgramGets404() throws Exception {
		mockMvc.perform(get(STATS, UUID.randomUUID()).with(signedInAs(coordA)))
				.andExpect(status().isNotFound());
	}

	@Test
	void semesterWithPeerMentoringSwitchedOffGets403EvenForAnAdmin() throws Exception {
		Program officeHoursOnly = new Program();
		officeHoursOnly.setId(UUID.randomUUID());
		officeHoursOnly.setName("Office Hours Term");
		officeHoursOnly.setProgramType(ProgramType.SEMESTER);
		officeHoursOnly.setFeatures(java.util.EnumSet.of(ProgramFeature.OFFICE_HOURS));
		officeHoursOnly.setCreatedBy(admin.getId());
		officeHoursOnly.setCreatedAt(Instant.now());
		officeHoursOnly.setStatus(ProgramStatus.ACTIVE);
		programRepository.saveAndFlush(officeHoursOnly);

		mockMvc.perform(get(STATS, officeHoursOnly.getId()).with(signedInAs(admin)))
				.andExpect(status().isForbidden());
	}

	@Test
	void adminReadsAnyProgramStatisticsAndExportsCsvAndXlsx() throws Exception {
		mockMvc.perform(get(STATS, programB.getId()).with(signedInAs(admin)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.summary.totalParticipants").value(1))
				.andExpect(jsonPath("$.participants[0].fullName").value("Other Student"));

		byte[] csvBytes = mockMvc.perform(get(EXPORT, programA.getId())
				.param("format", "CSV")
				.with(signedInAs(admin)))
				.andExpect(status().isOk())
				.andExpect(header().string("X-Content-Type-Options", "nosniff"))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store, private"))
				.andReturn().getResponse().getContentAsByteArray();
		String csv = new String(csvBytes, StandardCharsets.UTF_8);
		assertThat(csv).contains("Mentor One", "Student Active", "Student Zero", "08.12.2026 13:00");

		byte[] xlsxBytes = mockMvc.perform(get(EXPORT, programA.getId())
				.param("format", "XLSX")
				.with(signedInAs(coordA)))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.CONTENT_TYPE,
						"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
				.andReturn().getResponse().getContentAsByteArray();
		// PK zip magic header confirms valid XLSX archive.
		assertThat(xlsxBytes).startsWith((byte) 'P', (byte) 'K');
	}

	@Test
	void exportHoldsOnlyThePeopleTheRoleAndActivityFilterSelects() throws Exception {
		String notTaking = new String(mockMvc.perform(get(EXPORT, programA.getId())
				.param("format", "CSV")
				.param("activity", "NOT_TAKING")
				.with(signedInAs(coordA)))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
		assertThat(notTaking).contains("Student Zero", "Mentor One").doesNotContain("Student Active");

		String studentsNotTaking = new String(mockMvc.perform(get(EXPORT, programA.getId())
				.param("format", "CSV")
				.param("role", "STUDENT")
				.param("activity", "NOT_TAKING")
				.with(signedInAs(coordA)))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
		assertThat(studentsNotTaking).contains("Student Zero").doesNotContain("Mentor One", "Student Active");

		String notGiving = new String(mockMvc.perform(get(EXPORT, programA.getId())
				.param("format", "CSV")
				.param("activity", "NOT_GIVING")
				.with(signedInAs(coordA)))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
		assertThat(notGiving).doesNotContain("Mentor One", "Student Zero", "Student Active");
	}

	private AppUser user(String name, UserRole role, UUID programId, Organization organization) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@stats.invalid");
		user.setRole(role);
		user.setStatus(UserAccountStatus.APPROVED);
		user.setProgramId(programId);
		user.setOrganization(organization);
		return userRepository.saveAndFlush(user);
	}

	private Organization personalOrg(String name) {
		Organization org = new Organization();
		org.setName(name);
		org.setPersonal(true);
		return organizationRepository.saveAndFlush(org);
	}

	private Program peerProgram(String name, AppUser createdBy) {
		Program program = new Program();
		program.setId(UUID.randomUUID());
		program.setName(name);
		program.setProgramType(ProgramType.SEMESTER);
		program.setFeatures(java.util.EnumSet.of(ProgramFeature.PEER_MENTORING, ProgramFeature.ISKUR));
		program.setCreatedBy(createdBy.getId());
		program.setCreatedAt(Instant.now());
		program.setStatus(ProgramStatus.ACTIVE);
		program.setStartDate(LocalDate.of(2026, 10, 1));
		program.setEndDate(LocalDate.of(2027, 1, 31));
		return programRepository.saveAndFlush(program);
	}

	private void assignCoordinator(Program program, AppUser coordinator, ProgramFeature feature) {
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(program.getId());
		link.setUserId(coordinator.getId());
		link.setAddedBy(admin.getId());
		link.setCreatedAt(Instant.now());
		programCoordinatorRepository.saveAndFlush(link);

		programCoordinatorFeatureRepository.saveAndFlush(
				new ProgramCoordinatorFeature(program.getId(), coordinator.getId(), feature));
	}

	private MentorshipRequest saveRequest(
			Program program, AppUser requester, Organization org, AppUser mentor, MentorshipRequestStatus status) {
		MentorshipRequest request = new MentorshipRequest();
		request.setProgram(program);
		request.setRequester(requester);
		request.setOrganization(org);
		request.setMentor(mentor);
		request.setRequestedForName(requester.getFullName());
		request.setSupportArea(PeerTopicCategory.ACADEMIC_DEVELOPMENT.name());
		request.setSummary("Study plan");
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(status);
		return mentorshipRequestRepository.saveAndFlush(request);
	}

	private void saveMeeting(
			Organization org, AppUser mentor, MentorshipRequest req, Instant at, int minutes,
			MeetingStatus status, Instant heldConfirmedAt, boolean cancelledWithReason) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(org);
		meeting.setMentor(mentor);
		meeting.setMentorshipRequest(req);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(minutes);
		meeting.setStatus(status);
		meeting.setHeldConfirmedAt(heldConfirmedAt);
		if (cancelledWithReason) {
			meeting.cancel(req.getRequester(), at.minus(Duration.ofHours(3)),
					PeerSessionCancelCategory.EXAM_OR_CLASS, "Exam conflict");
		}
		meetingRepository.saveAndFlush(meeting);
	}
}
