package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.security.AppUserPrincipal;
import com.dps.teknokent.util.MeetingSlotTimes;

import jakarta.persistence.EntityManager;

/**
 * The coordinator home of a peer-mentoring program (Hocam, 15 Dec): its cards, its week and its actions count the
 * program's peer matches, which have no startup team behind them, and only the programs the coordinator runs.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "app.edition=ODTU")
class CoordinatorHomePeerIntegrationTest {

	private static final String HOME = "/api/coordinator/overview";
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
	private MeetingRepository meetingRepository;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private EntityManager entityManager;

	private final Instant now = Instant.now();
	private AppUser admin;
	private AppUser coordinator;
	private AppUser otherCoordinator;
	private Program program;
	private Meeting nextSession;
	private MentorshipRequest unscheduled;
	private MentorshipRequest waiting;

	@BeforeEach
	void setUp() {
		admin = user("Admin Test", UserRole.ADMIN, null);
		coordinator = user("Program Koordinatörü", UserRole.COORDINATOR, null);
		otherCoordinator = user("Başka Koordinatör", UserRole.COORDINATOR, null);
		program = peerProgram("Akran Mentörlüğü 2026", coordinator);
		Program otherProgram = peerProgram("Başka Program", otherCoordinator);
		AppUser mentor = user("Mert Demir", UserRole.MENTEE, program.getId());

		MentorshipRequest booked = request(user("Ayşe Yıldız", UserRole.MENTEE, program.getId()), mentor, program,
				MentorshipRequestStatus.ACCEPTED, Duration.ofDays(10));
		meeting(booked, now.minus(Duration.ofDays(6)), MeetingStatus.SCHEDULED);
		nextSession = meeting(booked, now.plus(Duration.ofHours(2)), MeetingStatus.SCHEDULED);
		// Last met twenty days ago, with no report sent and nothing ahead: stale, and its report is late.
		MentorshipRequest silent = request(user("Can Kaya", UserRole.MENTEE, program.getId()), mentor, program,
				MentorshipRequestStatus.ACCEPTED, Duration.ofDays(30));
		meeting(silent, now.minus(Duration.ofDays(20)), MeetingStatus.SCHEDULED);
		unscheduled = request(user("Deniz Ak", UserRole.MENTEE, program.getId()), mentor, program,
				MentorshipRequestStatus.ACCEPTED, Duration.ofDays(5));
		waiting = request(user("Elif Su", UserRole.MENTEE, program.getId()), mentor, program,
				MentorshipRequestStatus.PENDING, null);
		jdbcTemplate.update("update mentorship_request set created_at = ? where id = ?",
				Timestamp.from(now.minus(Duration.ofDays(5))), waiting.getId());
		// Another coordinator's program: none of it reaches this home.
		MentorshipRequest elsewhere = request(user("Ece Yılmaz", UserRole.MENTEE, otherProgram.getId()), mentor,
				otherProgram, MentorshipRequestStatus.ACCEPTED, Duration.ofDays(40));
		meeting(elsewhere, now.plus(Duration.ofHours(1)), MeetingStatus.SCHEDULED);
		entityManager.flush();
		entityManager.clear();
	}

	@Test
	void theHomeCountsThePeerMatchesOfTheCoordinatorsProgram() throws Exception {
		mockMvc.perform(get(HOME).with(as(coordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.metrics.activeMentorships").value(3))
				.andExpect(jsonPath("$.metrics.mentoredTeams").value(3))
				.andExpect(jsonPath("$.metrics.activeMentors").value(1))
				.andExpect(jsonPath("$.metrics.staleMentorships").value(1))
				.andExpect(jsonPath("$.metrics.overdueActions").value(2))
				.andExpect(jsonPath("$.metrics.openBottlenecks").value(0))
				.andExpect(jsonPath("$.metrics.slowMentors").value(1))
				.andExpect(jsonPath("$.nextMeeting.meetingId").value(nextSession.getId().toString()))
				.andExpect(jsonPath("$.nextMeeting.peer").value(true))
				.andExpect(jsonPath("$.nextMeeting.mentorName").value("Mert Demir"))
				.andExpect(jsonPath("$.nextMeeting.organizationName").value("Ayşe Yıldız"))
				.andExpect(jsonPath("$.nextMeeting.sequence").value(2))
				.andExpect(jsonPath("$.agenda[?(@.kind == 'MEETING')].subtitle").value("Mert Demir ↔ Ayşe Yıldız"))
				.andExpect(jsonPath("$.agenda[?(@.kind == 'DEADLINE')].subtitle").value("Akran Mentörlüğü 2026"))
				.andExpect(jsonPath("$.actions.unscheduledMatches.length()").value(1))
				.andExpect(jsonPath("$.actions.unscheduledMatches[0].requestId").value(unscheduled.getId().toString()))
				.andExpect(jsonPath("$.actions.unscheduledMatches[0].menteeName").value("Deniz Ak"))
				.andExpect(jsonPath("$.actions.waitingRequests.length()").value(1))
				.andExpect(jsonPath("$.actions.waitingRequests[0].requestId").value(waiting.getId().toString()))
				.andExpect(jsonPath("$.actions.waitingRequests[0].waitingDays").value(5))
				.andExpect(jsonPath("$.actions.reportsToReview.length()").value(0));
	}

	@Test
	void theTakvimShowsTheCoordinatorsPeerSessionsWithTheirMentee() throws Exception {
		LocalDate today = LocalDate.now(MeetingSlotTimes.APP_ZONE);
		String calendar = mockMvc.perform(get("/api/coordinator/calendar")
				.param("from", today.minusDays(7).toString())
				.param("to", today.plusDays(7).toString())
				.with(as(coordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items.length()").value(2))
				.andExpect(jsonPath("$.items[*].peer").value(everyItem(is(true))))
				.andExpect(jsonPath("$.items[*].organizationName").value(everyItem(is("Ayşe Yıldız"))))
				.andExpect(jsonPath("$.items[*].mentorName").value(everyItem(is("Mert Demir"))))
				.andExpect(jsonPath("$.items[*].sequence").value(contains(1, 2)))
				.andExpect(jsonPath("$.items[1].id").value(nextSession.getId().toString()))
				.andExpect(jsonPath("$.summary.meetings").value(2))
				.andReturn().getResponse().getContentAsString();

		assertThat(calendar).doesNotContain("Ece Yılmaz");
	}

	@Test
	void theAdminHomeCarriesEachRunningPeerProgramsMatches() throws Exception {
		String programId = program.getId().toString();
		String row = "$.peerPrograms[?(@.programId == '" + programId + "')]";
		mockMvc.perform(get("/api/admin/overview").with(as(admin)))
				.andExpect(status().isOk())
				.andExpect(jsonPath(row + ".students").value(contains(3)))
				.andExpect(jsonPath(row + ".mentors").value(contains(1)))
				.andExpect(jsonPath(row + ".activeMatches").value(contains(3)))
				.andExpect(jsonPath(row + ".stale").value(contains(1)))
				.andExpect(jsonPath(row + ".unscheduled").value(contains(1)))
				.andExpect(jsonPath(row + ".waitingRequests").value(contains(1)))
				.andExpect(jsonPath(row + ".staleMatches[0].menteeName").value(contains("Can Kaya")))
				.andExpect(jsonPath(row + ".staleMatches[0].waitingDays").value(contains(20)));
	}

	@Test
	void anotherProgramsCoordinatorSeesOnlyTheirOwnMatch() throws Exception {
		String home = mockMvc.perform(get(HOME).with(as(otherCoordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.metrics.activeMentorships").value(1))
				.andExpect(jsonPath("$.nextMeeting.organizationName").value("Ece Yılmaz"))
				.andReturn().getResponse().getContentAsString();

		assertThat(home).doesNotContain("Ayşe Yıldız", "Deniz Ak", "Elif Su");
	}

	@Test
	void anAdminPickingOneProgramSeesOnlyIt() throws Exception {
		mockMvc.perform(get(HOME).param("programId", program.getId().toString()).with(as(admin)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.metrics.activeMentorships").value(3))
				.andExpect(jsonPath("$.nextMeeting.organizationName").value("Ayşe Yıldız"));
	}

	@Test
	void theHomeCarriesNoTextTheStudentsWrote() throws Exception {
		String home = mockMvc.perform(get(HOME).with(as(coordinator))).andReturn().getResponse()
				.getContentAsString();

		assertThat(home).doesNotContain(PRIVATE_SUMMARY);
	}

	/** The student's request, filed under their personal team, as the peer-mentoring screens file it. */
	private MentorshipRequest request(AppUser requester, AppUser peerMentor, Program in,
			MentorshipRequestStatus status, Duration acceptedAgo) {
		Organization team = new Organization();
		team.setName(requester.getFullName());
		team.setPersonal(true);
		team = organizationRepository.saveAndFlush(team);
		requester.setOrganization(team);
		userRepository.saveAndFlush(requester);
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
		request.setStatus(status);
		if (acceptedAgo != null) {
			request.setAcceptedAt(now.minus(acceptedAgo));
		}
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
		user.setEmail(UUID.randomUUID() + "@coordinator-home-peer.test");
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
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "coordinator-home-peer-test-uid"),
				null, List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()))));
	}
}
