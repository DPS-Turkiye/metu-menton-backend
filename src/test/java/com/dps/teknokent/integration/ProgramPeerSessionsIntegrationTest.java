package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerMeetingType;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.PeerMeetingReport;
import com.dps.teknokent.entity.PeerWeeklyReport;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.PeerMeetingReportRepository;
import com.dps.teknokent.repository.PeerWeeklyReportRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.security.AppUserPrincipal;
import com.dps.teknokent.util.MeetingSlotTimes;

/**
 * Görüşmeler (#144 B): a program's coordinators and admins list its peer sessions one row each, with the status the
 * mentor marked and the mentee's rating; a coordinator of another program, or a student, gets nothing.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "app.edition=ODTU")
class ProgramPeerSessionsIntegrationTest {

	private static final String LIST = "/api/coordinator/programs/{id}/peer-sessions";
	private static final String EXPORT = "/api/coordinator/programs/{id}/peer-sessions/export";
	private static final String DETAIL = "/api/coordinator/programs/{id}/peer-sessions/{meetingId}";
	private static final String REVIEW_MEETING = "/api/peer-mentoring/reports/review/meetings/{id}";
	private static final String PRIVATE_SUMMARY = "Ailemle ilgili özel bir konu";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private ProgramRepository programRepository;
	@Autowired
	private ProgramCoordinatorRepository programCoordinatorRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private MentorshipRequestRepository mentorshipRequestRepository;
	@Autowired
	private ProgramStartupRepository programStartupRepository;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private MeetingFeedbackRepository meetingFeedbackRepository;
	@Autowired
	private PeerMeetingReportRepository meetingReportRepository;
	@Autowired
	private PeerWeeklyReportRepository weeklyReportRepository;

	private final Instant now = Instant.now();
	private AppUser admin;
	private AppUser coordinator;
	private AppUser otherCoordinator;
	private AppUser mentor;
	private AppUser mentee;
	private Program program;
	private Meeting held;
	private Meeting noShow;
	private Meeting unmarked;
	private Meeting planned;
	private Meeting cancelled;
	private Meeting otherProgramsSession;

	@BeforeEach
	void setUp() {
		admin = user("Admin Test", UserRole.ADMIN, null);
		coordinator = user("Program Koordinatörü", UserRole.COORDINATOR, null);
		otherCoordinator = user("Başka Koordinatör", UserRole.COORDINATOR, null);
		program = peerProgram("Akran Mentörlüğü 2026", coordinator);
		Program otherProgram = peerProgram("Başka Program", otherCoordinator);
		mentor = user("Mert Demir", UserRole.MENTEE, program.getId());
		mentee = user("Ayşe Yıldız", UserRole.MENTEE, program.getId());
		AppUser otherMentee = user("Ece Yılmaz", UserRole.MENTEE, otherProgram.getId());

		MentorshipRequest request = request(mentee, mentor, program);
		held = meeting(request, now.minus(Duration.ofDays(3)), MeetingStatus.SCHEDULED);
		held.setHeldConfirmedAt(now.minus(Duration.ofDays(3)));
		meetingRepository.saveAndFlush(held);
		noShow = meeting(request, now.minus(Duration.ofDays(2)), MeetingStatus.SCHEDULED);
		noShow.setNoShowAt(now.minus(Duration.ofDays(2)));
		meetingRepository.saveAndFlush(noShow);
		unmarked = meeting(request, now.minus(Duration.ofDays(1)), MeetingStatus.SCHEDULED);
		planned = meeting(request, now.plus(Duration.ofDays(2)), MeetingStatus.SCHEDULED);
		cancelled = meeting(request, now.plus(Duration.ofDays(1)), MeetingStatus.CANCELLED);
		otherProgramsSession = meeting(request(otherMentee, mentor, otherProgram), now.minus(Duration.ofDays(1)),
				MeetingStatus.SCHEDULED);

		feedback(held, mentee, List.of(4, 5));
		// The mentor's own feedback is not the session's rating.
		feedback(unmarked, mentor, List.of(1));
	}

	@Test
	void theCoordinatorSeesEverySessionOfTheProgramWithItsStatusAndTheMenteesRating() throws Exception {
		mockMvc.perform(range(get(LIST, program.getId())).with(as(coordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.sessions.totalElements").value(5))
				.andExpect(jsonPath("$.sessions.content[0].meetingId").value(planned.getId().toString()))
				.andExpect(jsonPath("$.sessions.content[0].state").value("PLANNED"))
				.andExpect(jsonPath("$.sessions.content[1].state").value("CANCELLED"))
				.andExpect(jsonPath("$.sessions.content[2].state").value("UNMARKED"))
				.andExpect(jsonPath("$.sessions.content[2].rating").doesNotExist())
				.andExpect(jsonPath("$.sessions.content[3].state").value("NO_SHOW"))
				.andExpect(jsonPath("$.sessions.content[4].meetingId").value(held.getId().toString()))
				.andExpect(jsonPath("$.sessions.content[4].state").value("HELD"))
				.andExpect(jsonPath("$.sessions.content[4].rating").value(4.5))
				.andExpect(jsonPath("$.sessions.content[4].mentor.name").value("Mert Demir"))
				.andExpect(jsonPath("$.sessions.content[4].mentee.name").value("Ayşe Yıldız"))
				.andExpect(jsonPath("$.sessions.content[4].category").value("CAREER_INTERNSHIP"))
				.andExpect(jsonPath("$.sessions.content[4].format").value("IN_PERSON"))
				.andExpect(jsonPath("$.mentors.length()").value(1))
				.andExpect(jsonPath("$.mentees[0].id").value(mentee.getId().toString()));
	}

	/** Program raporu's cards: "Görüşme gerçekleşme" and the active mentorings read these rows. */
	@Test
	void theProgramReportCountsTheRunningPeerMatchesAndWhichOfTheirSessionsWereHeld() throws Exception {
		MentorshipRequest ended = request(user("Can Kaya", UserRole.MENTEE, program.getId()), mentor, program);
		ended.setStatus(MentorshipRequestStatus.CANCELLED);
		mentorshipRequestRepository.saveAndFlush(ended);

		mockMvc.perform(get("/api/coordinator/programs/{id}/report", program.getId()).with(as(coordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.mentorships.length()").value(1))
				.andExpect(jsonPath("$.mentorships[0].mentorName").value("Mert Demir"))
				.andExpect(jsonPath("$.mentorships[0].organizationName").value("Ayşe Yıldız"))
				.andExpect(jsonPath("$.mentorships[0].status").value("ACTIVE"))
				// The unmarked session yesterday took place; the no-show two days ago did not.
				.andExpect(jsonPath("$.mentorships[0].daysSinceMeeting").value(1))
				.andExpect(jsonPath("$.meetings.length()").value(5))
				.andExpect(jsonPath("$.meetings[?(@.status == 'COMPLETED')]").value(hasSize(1)))
				.andExpect(jsonPath("$.meetings[?(@.status == 'SCHEDULED')]").value(hasSize(3)))
				.andExpect(jsonPath("$.meetings[?(@.status == 'CANCELLED')]").value(hasSize(1)))
				.andExpect(jsonPath("$.meetingsLast8Weeks").value(3));
	}

	/** A startup's student may be mentored by a peer too; their sessions sit on the startup and count once. */
	@Test
	void theProgramReportCountsAPeerSessionOnceWhenTheMenteesTeamIsInTheProgram() throws Exception {
		ProgramStartup startup = new ProgramStartup();
		startup.setId(UUID.randomUUID());
		startup.setProgramId(program.getId());
		startup.setOrganizationId(mentee.getOrganization().getId());
		startup.setCreatedAt(now);
		programStartupRepository.saveAndFlush(startup);

		mockMvc.perform(get("/api/coordinator/programs/{id}/report", program.getId()).with(as(coordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.meetings.length()").value(5))
				.andExpect(jsonPath("$.meetingsLast8Weeks").value(3));
	}

	@Test
	void theFiltersAndThePageNarrowTheRows() throws Exception {
		mockMvc.perform(range(get(LIST, program.getId())).param("state", "NO_SHOW").with(as(coordinator)))
				.andExpect(jsonPath("$.sessions.totalElements").value(1))
				.andExpect(jsonPath("$.sessions.content[0].meetingId").value(noShow.getId().toString()));
		mockMvc.perform(range(get(LIST, program.getId())).param("menteeId", UUID.randomUUID().toString())
				.with(as(coordinator)))
				.andExpect(jsonPath("$.sessions.totalElements").value(0));
		mockMvc.perform(range(get(LIST, program.getId())).param("mentorId", mentor.getId().toString())
				.param("size", "2").param("page", "1").with(as(admin)))
				.andExpect(jsonPath("$.sessions.totalElements").value(5))
				.andExpect(jsonPath("$.sessions.totalPages").value(3))
				.andExpect(jsonPath("$.sessions.content.length()").value(2))
				.andExpect(jsonPath("$.sessions.content[0].meetingId").value(unmarked.getId().toString()));
	}

	@Test
	void anotherProgramsCoordinatorAndTheStudentsGetNothing() throws Exception {
		for (AppUser outsider : List.of(otherCoordinator, mentor, mentee)) {
			int status = mockMvc.perform(range(get(LIST, program.getId())).with(as(outsider))).andReturn()
					.getResponse().getStatus();
			assertThat(status).as(outsider.getFullName()).isIn(400, 403);
			int exportStatus = mockMvc.perform(range(get(EXPORT, program.getId())).with(as(outsider))).andReturn()
					.getResponse().getStatus();
			assertThat(exportStatus).as(outsider.getFullName()).isIn(400, 403);
		}
	}

	@Test
	void aSessionsDetailSaysWhereItsReportStandsAndLinksItOnlyOnceTheReviewerMayOpenIt() throws Exception {
		mockMvc.perform(get(DETAIL, program.getId(), held.getId()).with(as(coordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.session.meetingId").value(held.getId().toString()))
				.andExpect(jsonPath("$.session.state").value("HELD"))
				.andExpect(jsonPath("$.session.rating").value(4.5))
				.andExpect(jsonPath("$.report").value("NOT_SENT"))
				.andExpect(jsonPath("$.reportId").doesNotExist());

		PeerMeetingReport report = sentReport(held);
		mockMvc.perform(get(DETAIL, program.getId(), held.getId()).with(as(coordinator)))
				.andExpect(jsonPath("$.report").value("WITH_WEEKLY_SUMMARY"))
				.andExpect(jsonPath("$.reportId").doesNotExist());

		sentWeekOf(held);
		mockMvc.perform(get(DETAIL, program.getId(), held.getId()).with(as(admin)))
				.andExpect(jsonPath("$.report").value("READABLE"))
				.andExpect(jsonPath("$.reportId").value(report.getId().toString()));
		// The id opens on the review screen the detail links to.
		mockMvc.perform(get(REVIEW_MEETING, report.getId()).with(as(coordinator))).andExpect(status().isOk());
	}

	@Test
	void aSessionOutsideTheProgramOrAnOutsiderGetsNoDetail() throws Exception {
		mockMvc.perform(get(DETAIL, program.getId(), otherProgramsSession.getId()).with(as(coordinator)))
				.andExpect(status().isNotFound());
		mockMvc.perform(get(DETAIL, program.getId(), UUID.randomUUID()).with(as(coordinator)))
				.andExpect(status().isNotFound());
		// Not this program's coordinator (or not staff at all): the program is not theirs to manage.
		for (AppUser outsider : List.of(otherCoordinator, mentor, mentee)) {
			int status = mockMvc.perform(get(DETAIL, program.getId(), held.getId()).with(as(outsider))).andReturn()
					.getResponse().getStatus();
			assertThat(status).as(outsider.getFullName()).isEqualTo(400);
		}
	}

	@Test
	void aSemesterCoordinatorWhoDoesNotRunPeerMentoringIsForbidden() throws Exception {
		AppUser officeHoursCoordinator = user("Ofis Saati Koordinatörü", UserRole.COORDINATOR, null);
		Program semester = peerProgram("2026 Güz", officeHoursCoordinator);
		semester.setProgramType(ProgramType.SEMESTER);
		semester.setFeatures(EnumSet.of(ProgramFeature.PEER_MENTORING, ProgramFeature.OFFICE_HOURS));
		programRepository.saveAndFlush(semester);

		// A co-coordinator holds only the features assigned to them, and none was.
		mockMvc.perform(get(DETAIL, semester.getId(), held.getId()).with(as(officeHoursCoordinator)))
				.andExpect(status().isForbidden());
	}

	@Test
	void aPlannedOrCancelledSessionExpectsNoReport() throws Exception {
		for (Meeting none : List.of(planned, cancelled, noShow)) {
			mockMvc.perform(get(DETAIL, program.getId(), none.getId()).with(as(coordinator)))
					.andExpect(status().isOk())
					.andExpect(jsonPath("$.report").value("NOT_EXPECTED"))
					.andExpect(jsonPath("$.reportId").doesNotExist());
		}
		mockMvc.perform(get(DETAIL, program.getId(), unmarked.getId()).with(as(coordinator)))
				.andExpect(jsonPath("$.report").value("NOT_SENT"));
	}

	private PeerMeetingReport sentReport(Meeting meeting) {
		PeerMeetingReport report = new PeerMeetingReport();
		report.setId(UUID.randomUUID());
		report.setMeetingId(meeting.getId());
		report.setMentorId(mentor.getId());
		report.setMenteeId(mentee.getId());
		report.setProgramId(program.getId());
		report.setMeetingType(PeerMeetingType.FIRST);
		report.setMeetingFormat(PeerMeetingFormat.IN_PERSON);
		report.setActualDurationMinutes(30);
		report.setCreatedAt(now);
		report.submit(now);
		return meetingReportRepository.saveAndFlush(report);
	}

	private void sentWeekOf(Meeting meeting) {
		LocalDate day = LocalDate.ofInstant(meeting.getScheduledAt(), MeetingSlotTimes.APP_ZONE);
		PeerWeeklyReport week = new PeerWeeklyReport();
		week.setId(UUID.randomUUID());
		week.setMentorId(mentor.getId());
		week.setProgramId(program.getId());
		week.setWeekStart(day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)));
		week.setCreatedAt(now);
		week.submit(now);
		weeklyReportRepository.saveAndFlush(week);
	}

	@Test
	void neitherTheListNorTheExportCarriesTheStudentsOwnText() throws Exception {
		String list = mockMvc.perform(range(get(LIST, program.getId())).with(as(coordinator)))
				.andReturn().getResponse().getContentAsString();
		String csv = mockMvc.perform(range(get(EXPORT, program.getId())).param("format", "CSV")
				.with(as(coordinator)))
				.andExpect(status().isOk())
				.andExpect(header().string("Content-Type", startsWith("text/csv")))
				.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

		assertThat(list).doesNotContain(PRIVATE_SUMMARY).doesNotContain("Ece Yılmaz");
		assertThat(csv).doesNotContain(PRIVATE_SUMMARY).contains("Ayşe Yıldız").contains("Gelmedi")
				.contains("Kariyer ve Staj").doesNotContain("Ece Yılmaz");
	}

	private MockHttpServletRequestBuilder range(MockHttpServletRequestBuilder call) {
		LocalDate today = LocalDate.ofInstant(now, MeetingSlotTimes.APP_ZONE);
		return call.param("from", today.minusDays(7).toString()).param("to", today.plusDays(7).toString());
	}

	private void feedback(Meeting meeting, AppUser author, List<Integer> ratings) {
		MeetingFeedback feedback = new MeetingFeedback();
		feedback.setMeeting(meeting);
		feedback.setAuthor(author);
		feedback.setCreatedAt(now);
		feedback.getRatings().addAll(ratings);
		meetingFeedbackRepository.saveAndFlush(feedback);
	}

	/** The student's request, filed under their personal team, as the peer-mentoring screens file it. */
	private MentorshipRequest request(AppUser requester, AppUser peerMentor, Program in) {
		Organization team = requester.getOrganization();
		if (team == null) {
			team = new Organization();
			team.setName(requester.getFullName());
			team.setPersonal(true);
			team = organizationRepository.saveAndFlush(team);
			requester.setOrganization(team);
			userRepository.saveAndFlush(requester);
		}
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(requester);
		request.setMentor(peerMentor);
		request.setOrganization(team);
		request.setProgram(in);
		request.setRequestedForName(requester.getFullName());
		request.setSupportArea("CAREER_INTERNSHIP");
		request.setSummary(PRIVATE_SUMMARY);
		request.setUrgency(MentorshipRequestUrgency.NOT_URGENT);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.IN_PERSON);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		request.setAcceptedAt(now.minus(Duration.ofDays(10)));
		return mentorshipRequestRepository.saveAndFlush(request);
	}

	private Meeting meeting(MentorshipRequest request, Instant at, MeetingStatus status) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(request.getOrganization());
		meeting.setMentor(request.getMentor());
		meeting.setMentorshipRequest(request);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(45);
		meeting.setStatus(status);
		return meetingRepository.saveAndFlush(meeting);
	}

	private AppUser user(String name, UserRole role, UUID programId) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@peer-sessions.test");
		user.setRole(role);
		user.setProgramId(programId);
		return userRepository.saveAndFlush(user);
	}

	private Program peerProgram(String name, AppUser coordinatedBy) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName(name);
		created.setCreatedBy(admin.getId());
		created.setCreatedAt(Instant.now());
		created.setStatus(ProgramStatus.ACTIVE);
		created.setProgramType(ProgramType.PEER_MENTORING);
		created = programRepository.saveAndFlush(created);
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(created.getId());
		link.setUserId(coordinatedBy.getId());
		link.setAddedBy(admin.getId());
		link.setCreatedAt(Instant.now());
		programCoordinatorRepository.saveAndFlush(link);
		return created;
	}

	private static RequestPostProcessor as(AppUser user) {
		return authentication(new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "peer-sessions-test-uid"), null,
				List.of()));
	}
}
