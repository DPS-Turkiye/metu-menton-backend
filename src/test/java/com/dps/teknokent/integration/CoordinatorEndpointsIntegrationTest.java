package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.CoordinatorConversation;
import com.dps.teknokent.entity.CoordinatorNote;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.CoordinatorConversationRepository;
import com.dps.teknokent.repository.CoordinatorMessageRepository;
import com.dps.teknokent.repository.CoordinatorNoteRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramEventRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.security.AppUserPrincipal;

/**
 * The browser reaches every coordinator path with the caller's own session, so each one that names a program, or
 * something in one, must refuse a signed-in caller who does not run that program: a coordinator of another program,
 * the program's own mentor, or a student on one of its teams. Each call names the program's real coordinator as its
 * actor; the session must win.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CoordinatorEndpointsIntegrationTest {

	private static final String PROGRAM = "/api/coordinator/programs/{id}";
	private static final String VALIDATION_FAILED = "Request validation failed";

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
	private ProgramStartupRepository programStartupRepository;
	@Autowired
	private ProgramMentorRepository programMentorRepository;
	@Autowired
	private MentorshipRepository mentorshipRepository;
	@Autowired
	private CoordinatorNoteRepository noteRepository;
	@Autowired
	private CoordinatorConversationRepository conversationRepository;
	@Autowired
	private CoordinatorMessageRepository messageRepository;
	@Autowired
	private ProgramEventRepository programEventRepository;

	private AppUser admin;
	private AppUser coordinator;
	private AppUser otherCoordinator;
	private AppUser mentor;
	private AppUser student;
	private Program program;
	private Organization team;
	private Mentorship mentorship;
	private CoordinatorNote note;
	private CoordinatorConversation conversation;

	@BeforeEach
	void setUp() {
		admin = user("Yönetici", UserRole.ADMIN);
		coordinator = user("Koordinatör", UserRole.COORDINATOR);
		otherCoordinator = user("Başka Koordinatör", UserRole.COORDINATOR);
		mentor = user("Mentor", UserRole.MENTOR);
		program = program("Kuluçka 2026", coordinator);
		program("Ön Kuluçka 2026", otherCoordinator);

		Organization organization = new Organization();
		organization.setName("Döngü");
		team = organizationRepository.saveAndFlush(organization);
		ProgramStartup startup = new ProgramStartup();
		startup.setId(UUID.randomUUID());
		startup.setProgramId(program.getId());
		startup.setOrganizationId(team.getId());
		startup.setCreatedAt(Instant.now());
		programStartupRepository.saveAndFlush(startup);

		student = user("Öğrenci", UserRole.MENTEE);
		student.setOrganization(team);
		student.setProgramId(program.getId());
		student = userRepository.saveAndFlush(student);

		ProgramMentor membership = new ProgramMentor();
		membership.setId(UUID.randomUUID());
		membership.setProgramId(program.getId());
		membership.setMentorId(mentor.getId());
		membership.setStatus(ProgramMentorStatus.ACCEPTED);
		membership.setInvitedBy(ProgramMentorInvitedBy.COORDINATOR);
		membership.setCreatedAt(Instant.now());
		programMentorRepository.saveAndFlush(membership);

		Mentorship running = new Mentorship();
		running.setMentor(mentor);
		running.setOrganization(team);
		running.setProgram(program);
		running.setStatus(MentorshipStatus.ACTIVE);
		running.setStartDate(LocalDate.of(2026, 10, 1));
		mentorship = mentorshipRepository.saveAndFlush(running);

		CoordinatorNote written = new CoordinatorNote();
		written.setId(UUID.randomUUID());
		written.setMentorshipId(mentorship.getId());
		written.setAuthorId(coordinator.getId());
		written.setBody("İlk görüşme iyi geçti.");
		note = noteRepository.saveAndFlush(written);

		CoordinatorConversation thread = new CoordinatorConversation();
		thread.setId(UUID.randomUUID());
		thread.setProgramId(program.getId());
		thread.setOrganizationId(team.getId());
		thread.setCreatedAt(Instant.now());
		conversation = conversationRepository.saveAndFlush(thread);
	}

	@Test
	void someoneWhoDoesNotRunTheProgramIsRefusedOnEveryProgramPathEvenNamingItsCoordinator() throws Exception {
		for (AppUser caller : List.of(otherCoordinator, mentor, student)) {
			for (MockHttpServletRequestBuilder call : programCalls()) {
				expectRefused(caller, call);
			}
		}

		Program unchanged = programRepository.findById(program.getId()).orElseThrow();
		assertThat(unchanged.getName()).isEqualTo("Kuluçka 2026");
		assertThat(unchanged.getStatus()).isEqualTo(ProgramStatus.ACTIVE);
		assertThat(programEventRepository.findByProgramIdOrderByStartsAtAsc(program.getId())).isEmpty();
		assertThat(noteRepository.findById(note.getId())).isPresent();
		assertThat(noteRepository.findByMentorshipIdOrderByCreatedAtDesc(mentorship.getId())).hasSize(1);
		assertThat(programCoordinatorRepository.findByProgramIdAndUserId(program.getId(), otherCoordinator.getId()))
				.isEmpty();
	}

	@Test
	void someoneOutsideTheConversationOrTheTeamIsRefusedThere() throws Exception {
		for (AppUser caller : List.of(otherCoordinator, mentor)) {
			for (MockHttpServletRequestBuilder call : teamCalls()) {
				expectRefused(caller, call);
			}
		}

		assertThat(messageRepository.findByConversationIdOrderByCreatedAtAsc(conversation.getId())).isEmpty();
	}

	@Test
	void theProgramsCoordinatorAndTheAdminGetThroughWithoutNamingThemselves() throws Exception {
		for (AppUser caller : List.of(coordinator, admin)) {
			for (MockHttpServletRequestBuilder call : List.of(
					get(PROGRAM, program.getId()),
					get(PROGRAM + "/teams", program.getId()),
					get(PROGRAM + "/team-details/{o}", program.getId(), team.getId()),
					get("/api/coordinator/mentorships/{id}", mentorship.getId()),
					get("/api/coordinator/mentorships/{id}/notes", mentorship.getId()))) {
				mockMvc.perform(call.with(authentication(signedIn(caller)))).andExpect(status().isOk());
			}
		}
		mockMvc.perform(get("/api/coordinator-conversations/{id}/messages", conversation.getId())
				.with(authentication(signedIn(coordinator)))).andExpect(status().isOk());
	}

	/** Refused by the access rule itself: a 400 or 403, never a body the validation turned away first. */
	private void expectRefused(AppUser caller, MockHttpServletRequestBuilder call) throws Exception {
		MvcResult result = mockMvc.perform(call.with(authentication(signedIn(caller)))).andReturn();
		String body = result.getResponse().getContentAsString();
		String request = result.getRequest().getMethod() + " " + result.getRequest().getRequestURI() + " as "
				+ caller.getFullName();
		assertThat(result.getResponse().getStatus()).as(request).isIn(400, 403);
		assertThat(body).as(request).doesNotContain(VALIDATION_FAILED).doesNotContain("malformed");
	}

	/** Every coordinator endpoint of this edition that names the program or something in it. */
	private List<MockHttpServletRequestBuilder> programCalls() {
		String actor = coordinator.getId().toString();
		UUID id = program.getId();
		UUID unknown = UUID.randomUUID();
		String asCoordinator = "{\"actorId\":\"" + actor + "\"";
		return List.of(
				get(PROGRAM, id).param("actorId", actor),
				json(put(PROGRAM, id), asCoordinator + ",\"name\":\"Ele geçirildi\"}"),
				json(put(PROGRAM + "/phases", id), asCoordinator + ",\"phases\":[]}"),
				get(PROGRAM + "/events", id).param("actorId", actor),
				json(post(PROGRAM + "/events", id),
						asCoordinator
								+ ",\"title\":\"Demo\",\"kind\":\"EVENT\",\"startsAt\":\"2026-12-01T10:00:00Z\"}"),
				delete(PROGRAM + "/events/{e}", id, unknown).param("actorId", actor),
				get(PROGRAM + "/eligible-emails", id).param("actorId", actor),
				json(post(PROGRAM + "/eligible-emails", id), asCoordinator + ",\"emails\":[\"a@b.test\"]}"),
				delete(PROGRAM + "/eligible-emails/{e}", id, unknown).param("actorId", actor),
				json(put(PROGRAM + "/archive", id), asCoordinator + ",\"archived\":true}"),
				get(PROGRAM + "/coordinators", id).param("actorId", actor),
				json(post(PROGRAM + "/coordinators", id),
						asCoordinator + ",\"userId\":\"" + otherCoordinator.getId() + "\"}"),
				delete(PROGRAM + "/coordinators/{u}", id, coordinator.getId()).param("actorId", actor),
				post(PROGRAM + "/launch", id).param("actorId", actor),
				get(PROGRAM + "/teams", id).param("actorId", actor),
				json(post(PROGRAM + "/teams", id),
						asCoordinator + ",\"teams\":[{\"teamName\":\"Yeni\",\"leadEmail\":\"lead@team.test\"}]}"),
				json(put(PROGRAM + "/teams/{i}", id, unknown).param("actorId", actor),
						"{\"teamName\":\"Yeni\",\"leadEmail\":\"lead@team.test\"}"),
				delete(PROGRAM + "/teams/{i}", id, unknown).param("actorId", actor),
				post(PROGRAM + "/teams/{i}/send-code", id, unknown).param("actorId", actor),
				get(PROGRAM + "/team-details/{o}", id, team.getId()).param("actorId", actor),
				get(PROGRAM + "/team-people", id).param("q", "Öğ").param("actorId", actor),
				get(PROGRAM + "/approvals", id).param("actorId", actor),
				json(post(PROGRAM + "/approvals/people/{u}", id, student.getId()),
						asCoordinator + ",\"accepted\":true}"),
				json(post(PROGRAM + "/approvals/mentors/{m}", id, mentor.getId()),
						asCoordinator + ",\"accepted\":true}"),
				json(post(PROGRAM + "/approvals/startups/{o}", id, team.getId()),
						asCoordinator + ",\"accepted\":true}"),
				json(post(PROGRAM + "/approvals/team-changes/{r}", id, unknown), asCoordinator + ",\"accepted\":true}"),
				get(PROGRAM + "/without-team", id).param("actorId", actor),
				get(PROGRAM + "/mentors", id).param("actorId", actor),
				json(post(PROGRAM + "/mentors", id), asCoordinator + ",\"email\":\"new.mentor@mentor.test\"}"),
				delete(PROGRAM + "/mentors/{m}", id, mentor.getId()).param("actorId", actor),
				get(PROGRAM + "/mentors/{m}/review", id, mentor.getId()).param("actorId", actor),
				json(post(PROGRAM + "/mentors/{m}/decision", id, mentor.getId()),
						asCoordinator + ",\"accepted\":true}"),
				post(PROGRAM + "/mentor-invites/{i}/renew", id, unknown).param("actorId", actor),
				delete(PROGRAM + "/mentor-invites/{i}", id, unknown).param("actorId", actor),
				get(PROGRAM + "/matching", id).param("actorId", actor),
				get(PROGRAM + "/matching/{o}/suggestions", id, team.getId()).param("actorId", actor),
				json(post(PROGRAM + "/matching", id), asCoordinator + ",\"organizationId\":\"" + team.getId()
						+ "\",\"mentorId\":\"" + mentor.getId() + "\"}"),
				get("/api/coordinator/overview").param("programId", id.toString()).param("actorId", actor),
				get("/api/coordinator/calendar").param("from", "2026-11-01").param("to", "2026-11-30")
						.param("programId", id.toString()).param("actorId", actor),
				get("/api/coordinator/mentorships").param("programId", id.toString()).param("actorId", actor),
				get("/api/coordinator/mentorships/{m}", mentorship.getId()).param("actorId", actor),
				post("/api/coordinator/mentorships/{m}/remind", mentorship.getId()).param("actorId", actor),
				get("/api/coordinator/mentorships/{m}/notes", mentorship.getId()).param("actorId", actor),
				json(post("/api/coordinator/mentorships/{m}/notes", mentorship.getId()),
						asCoordinator + ",\"body\":\"Not\"}"),
				delete("/api/coordinator/notes/{n}", note.getId()).param("actorId", actor),
				get(PROGRAM + "/weeks", id).param("actorId", actor),
				json(put(PROGRAM + "/weeks", id), asCoordinator + ",\"weeks\":[]}"),
				json(put(PROGRAM + "/weeks/{w}/visibility", id, 1), asCoordinator + ",\"visibility\":\"AUTO\"}"),
				post(PROGRAM + "/weeks/align-dates", id).param("actorId", actor),
				json(post(PROGRAM + "/weekly-program/read", id),
						asCoordinator + ",\"documentId\":\"" + unknown + "\"}"),
				json(put(PROGRAM + "/weekly-program", id), asCoordinator + ",\"documentId\":\"" + unknown
						+ "\",\"weeks\":[{\"week\":1,\"title\":\"Hafta 1\",\"inferred\":false}],\"phases\":[],"
						+ "\"seenPhaseCount\":0,\"seenWeekCount\":0,\"keepPast\":false}"),
				get(PROGRAM + "/report", id).param("actorId", actor),
				get(PROGRAM + "/meeting-ratings", id).param("actorId", actor),
				get(PROGRAM + "/meeting-feedback", id).param("actorId", actor),
				get(PROGRAM + "/sessions", id).param("actorId", actor),
				get(PROGRAM + "/sessions/export", id).param("actorId", actor),
				get(PROGRAM + "/attendance", id).param("actorId", actor),
				get(PROGRAM + "/attendance/export", id).param("actorId", actor),
				get(PROGRAM + "/attendance/sessions", id).param("actorId", actor),
				post(PROGRAM + "/attendance/sessions/1/LESSON/qr", id).param("actorId", actor),
				post(PROGRAM + "/attendance/sessions/1/LESSON/qr/regenerate", id).param("actorId", actor),
				put(PROGRAM + "/attendance/sessions/1/LESSON/participants/{u}", id, student.getId())
						.param("actorId", actor),
				delete(PROGRAM + "/attendance/sessions/1/LESSON/participants/{u}", id, student.getId())
						.param("actorId", actor),
				get(PROGRAM + "/announcements", id).param("actorId", actor),
				json(post(PROGRAM + "/announcements", id), asCoordinator + ",\"body\":\"Duyuru\"}"),
				get(PROGRAM + "/assignments", id).param("actorId", actor),
				json(post(PROGRAM + "/assignments", id), asCoordinator + ",\"title\":\"Ödev\",\"fileRequired\":false}"),
				json(put(PROGRAM + "/assignments/{a}", id, unknown), asCoordinator + ",\"title\":\"Ödev\"}"),
				delete(PROGRAM + "/assignments/{a}", id, unknown).param("actorId", actor),
				get(PROGRAM + "/mentor-labels", id).param("actorId", actor),
				json(post(PROGRAM + "/mentor-labels", id), asCoordinator + ",\"name\":\"Finans\",\"color\":\"BLUE\"}"),
				json(put(PROGRAM + "/mentor-labels/{l}", id, unknown),
						asCoordinator + ",\"name\":\"Finans\",\"color\":\"BLUE\"}"),
				delete(PROGRAM + "/mentor-labels/{l}", id, unknown).param("actorId", actor),
				json(put(PROGRAM + "/mentors/{m}/labels", id, mentor.getId()), asCoordinator + ",\"labelIds\":[]}"),
				json(post("/api/coordinator-conversations"), asCoordinator + ",\"programId\":\"" + id
						+ "\",\"organizationId\":\"" + team.getId() + "\"}"));
	}

	/** Paths open to the team itself: the coordinator's conversation with it, and its bottlenecks. */
	private List<MockHttpServletRequestBuilder> teamCalls() {
		String actor = student.getId().toString();
		String asStudent = "{\"actorId\":\"" + actor + "\"";
		return List.of(
				get("/api/coordinator-conversations/{c}/messages", conversation.getId()).param("actorId", actor),
				json(post("/api/coordinator-conversations/{c}/messages", conversation.getId()),
						asStudent + ",\"body\":\"Merhaba\"}"),
				get("/api/organizations/{o}/bottlenecks", team.getId()).param("actorId", actor),
				json(post("/api/organizations/{o}/bottlenecks", team.getId()).param("actorId", actor),
						"{\"title\":\"Darboğaz\",\"severity\":\"LOW\"}"));
	}

	private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder call, String body) {
		return call.contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private AppUser user(String name, UserRole role) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@coordinator.test");
		user.setRole(role);
		user.setStatus(UserAccountStatus.APPROVED);
		return userRepository.saveAndFlush(user);
	}

	private Program program(String name, AppUser runner) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName(name);
		created.setCreatedBy(admin.getId());
		created.setCreatedAt(Instant.now());
		created.setStatus(ProgramStatus.ACTIVE);
		created.setStartDate(LocalDate.of(2026, 9, 1));
		created.setEndDate(LocalDate.of(2027, 1, 31));
		created = programRepository.saveAndFlush(created);
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(created.getId());
		link.setUserId(runner.getId());
		link.setAddedBy(admin.getId());
		link.setCreatedAt(Instant.now());
		programCoordinatorRepository.saveAndFlush(link);
		return created;
	}

	private static UsernamePasswordAuthenticationToken signedIn(AppUser user) {
		return new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "coordinator-test-uid"), null,
				List.of());
	}
}
