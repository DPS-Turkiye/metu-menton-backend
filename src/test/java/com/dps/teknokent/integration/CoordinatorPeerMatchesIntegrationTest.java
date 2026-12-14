package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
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

/**
 * Akran eşleşmeleri (#168): a coordinator sees the peer matches of the programs they run in Mentorluklarım, each with
 * its pair and sessions, whether a session is booked or not; a coordinator of another program, or a student, gets
 * nothing, and an admin sees every program.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "app.edition=ODTU")
class CoordinatorPeerMatchesIntegrationTest {

	private static final String LIST = "/api/coordinator/peer-matches";
	private static final String PRIVATE_SUMMARY = "Ailemle ilgili özel bir konu";
	private static final String PRIVATE_REASON = "Kişisel bir sebeple bıraktım";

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

	private final Instant now = Instant.now();
	private AppUser admin;
	private AppUser coordinator;
	private AppUser otherCoordinator;
	private AppUser mentor;
	private AppUser mentee;
	private Program program;
	private Program otherProgram;
	private MentorshipRequest unscheduled;
	private MentorshipRequest scheduled;
	private MentorshipRequest held;
	private MentorshipRequest ended;
	private MentorshipRequest elsewhere;
	private Meeting plannedSession;
	private Meeting heldSession;

	@BeforeEach
	void setUp() {
		admin = user("Admin Test", UserRole.ADMIN, null);
		coordinator = user("Program Koordinatörü", UserRole.COORDINATOR, null);
		otherCoordinator = user("Başka Koordinatör", UserRole.COORDINATOR, null);
		program = peerProgram("Akran Mentörlüğü 2026", coordinator);
		otherProgram = peerProgram("Başka Program", otherCoordinator);
		mentor = user("Mert Demir", UserRole.MENTEE, program.getId());
		mentee = user("Ayşe Yıldız", UserRole.MENTEE, program.getId());
		AppUser second = user("Can Kaya", UserRole.MENTEE, program.getId());
		AppUser third = user("Deniz Ak", UserRole.MENTEE, program.getId());
		AppUser fourth = user("Elif Su", UserRole.MENTEE, program.getId());
		AppUser otherMentee = user("Ece Yılmaz", UserRole.MENTEE, otherProgram.getId());

		unscheduled = request(second, mentor, program, MentorshipRequestStatus.ACCEPTED);
		scheduled = request(mentee, mentor, program, MentorshipRequestStatus.ACCEPTED);
		plannedSession = meeting(scheduled, now.plus(Duration.ofDays(2)), MeetingStatus.SCHEDULED);
		held = request(third, mentor, program, MentorshipRequestStatus.ACCEPTED);
		heldSession = meeting(held, now.minus(Duration.ofDays(3)), MeetingStatus.SCHEDULED);
		heldSession.setHeldConfirmedAt(now.minus(Duration.ofDays(3)));
		meetingRepository.saveAndFlush(heldSession);
		ended = request(fourth, mentor, program, MentorshipRequestStatus.CANCELLED);
		ended.cancel(fourth, PRIVATE_REASON, now.minus(Duration.ofDays(1)));
		mentorshipRequestRepository.saveAndFlush(ended);
		meeting(ended, now.minus(Duration.ofDays(1)), MeetingStatus.CANCELLED);
		// Still waiting for an answer: not a match.
		request(user("Fatma Tan", UserRole.MENTEE, program.getId()), mentor, program, MentorshipRequestStatus.PENDING);
		elsewhere = request(otherMentee, mentor, otherProgram, MentorshipRequestStatus.ACCEPTED);
		meeting(elsewhere, now.plus(Duration.ofDays(1)), MeetingStatus.SCHEDULED);
	}

	@Test
	void theCoordinatorSeesEachMatchOfTheirProgramWithItsPairAndSessions() throws Exception {
		mockMvc.perform(get(LIST).with(as(coordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(4))
				// Booked and still ahead.
				.andExpect(jsonPath("$[0].requestId").value(scheduled.getId().toString()))
				.andExpect(jsonPath("$[0].programName").value("Akran Mentörlüğü 2026"))
				.andExpect(jsonPath("$[0].mentor.name").value("Mert Demir"))
				.andExpect(jsonPath("$[0].mentee.name").value("Ayşe Yıldız"))
				.andExpect(jsonPath("$[0].category").value("CAREER_INTERNSHIP"))
				.andExpect(jsonPath("$[0].format").value("IN_PERSON"))
				.andExpect(jsonPath("$[0].ended").value(false))
				.andExpect(jsonPath("$[0].sessions.length()").value(1))
				.andExpect(jsonPath("$[0].sessions[0].meetingId").value(plannedSession.getId().toString()))
				.andExpect(jsonPath("$[0].sessions[0].state").value("PLANNED"))
				.andExpect(jsonPath("$[0].sessions[0].durationMinutes").value(45))
				// No session booked yet: still a match.
				.andExpect(jsonPath("$[1].requestId").value(unscheduled.getId().toString()))
				.andExpect(jsonPath("$[1].sessions.length()").value(0))
				// Held three days ago.
				.andExpect(jsonPath("$[2].requestId").value(held.getId().toString()))
				.andExpect(jsonPath("$[2].sessions[0].meetingId").value(heldSession.getId().toString()))
				.andExpect(jsonPath("$[2].sessions[0].state").value("HELD"))
				// Ended by the mentee: last, marked, with its cancelled session.
				.andExpect(jsonPath("$[3].requestId").value(ended.getId().toString()))
				.andExpect(jsonPath("$[3].ended").value(true))
				.andExpect(jsonPath("$[3].endedAt").isNotEmpty())
				.andExpect(jsonPath("$[3].sessions[0].state").value("CANCELLED"));
	}

	@Test
	void aCoordinatorGetsNothingFromAProgramTheyDoNotRun() throws Exception {
		String mine = mockMvc.perform(get(LIST).with(as(coordinator))).andReturn().getResponse()
				.getContentAsString();
		assertThat(mine).doesNotContain(elsewhere.getId().toString()).doesNotContain("Ece Yılmaz");

		mockMvc.perform(get(LIST).param("programId", otherProgram.getId().toString()).with(as(coordinator)))
				.andExpect(status().isForbidden());
		mockMvc.perform(get(LIST).param("programId", program.getId().toString()).with(as(otherCoordinator)))
				.andExpect(status().isForbidden());
		mockMvc.perform(get(LIST).with(as(otherCoordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].requestId").value(elsewhere.getId().toString()));
	}

	@Test
	void anAdminSeesEveryProgramOrTheOneTheyPick() throws Exception {
		String all = mockMvc.perform(get(LIST).with(as(admin)))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		assertThat(all).contains(scheduled.getId().toString(), unscheduled.getId().toString(),
				held.getId().toString(), ended.getId().toString(), elsewhere.getId().toString());

		mockMvc.perform(get(LIST).param("programId", otherProgram.getId().toString()).with(as(admin)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].mentee.name").value("Ece Yılmaz"));
	}

	@Test
	void theStudentsAreForbiddenWithOrWithoutAProgram() throws Exception {
		for (AppUser student : List.of(mentor, mentee)) {
			mockMvc.perform(get(LIST).with(as(student))).andExpect(status().isForbidden());
			mockMvc.perform(get(LIST).param("programId", program.getId().toString()).with(as(student)))
					.andExpect(status().isForbidden());
		}
	}

	@Test
	void theListCarriesNoTextTheStudentsWrote() throws Exception {
		String list = mockMvc.perform(get(LIST).with(as(coordinator))).andReturn().getResponse()
				.getContentAsString();

		assertThat(list).doesNotContain(PRIVATE_SUMMARY).doesNotContain(PRIVATE_REASON);
	}

	/** The student's request, filed under their personal team, as the peer-mentoring screens file it. */
	private MentorshipRequest request(AppUser requester, AppUser peerMentor, Program in,
			MentorshipRequestStatus status) {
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
		if (status != MentorshipRequestStatus.PENDING) {
			request.setAcceptedAt(now.minus(Duration.ofDays(10)));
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
		user.setEmail(UUID.randomUUID() + "@peer-matches.test");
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
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "peer-matches-test-uid"), null,
				List.of()));
	}
}
