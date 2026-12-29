package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.InstitutionDataSource;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.InstitutionPerson;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramCoordinatorFeature;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramPeerCategory;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.InstitutionPersonRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramCoordinatorFeatureRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramPeerCategoryRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.security.AppUserPrincipal;
import com.dps.teknokent.service.MentorshipRequestService;
import com.dps.teknokent.service.StudentProgramLookup;

/**
 * An İŞKUR semester and a peer mentoring semester outside İŞKUR running at once (Trello #127): their mentors and
 * students stay apart, each coordinator sees their own, and only the second waits for its requests to be opened.
 */
@SpringBootTest(properties = "app.edition=ODTU")
@AutoConfigureMockMvc
@Transactional
class TwoRunningProgramsIntegrationTest {

	private static final String CLOSED = MentorshipRequestService.PEER_REQUESTS_CLOSED;

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private ProgramRepository programRepository;
	@Autowired
	private ProgramCoordinatorRepository programCoordinatorRepository;
	@Autowired
	private ProgramCoordinatorFeatureRepository coordinatorFeatures;
	@Autowired
	private ProgramMentorRepository programMentorRepository;
	@Autowired
	private ProgramPeerCategoryRepository programPeerCategoryRepository;
	@Autowired
	private InstitutionPersonRepository institutionPersonRepository;
	@Autowired
	private MentorProfileRepository mentorProfileRepository;
	@Autowired
	private MentorAvailabilitySlotRepository slotRepository;
	@Autowired
	private MentorshipRequestRepository requests;

	private AppUser admin;
	private AppUser iskurCoordinator;
	private AppUser peerCoordinator;
	private Program iskur;
	private Program peer;
	private AppUser iskurStudent;
	private AppUser peerStudent;
	private AppUser iskurMentor;
	private AppUser peerMentor;

	@BeforeEach
	void setUp() {
		admin = user("Admin Test", UserRole.ADMIN, null);
		iskurCoordinator = user("İŞKUR Koordinatörü", UserRole.COORDINATOR, null);
		peerCoordinator = user("Akran Koordinatörü", UserRole.COORDINATOR, null);
		iskur = program("İŞKUR 2027", iskurCoordinator, ProgramFeature.PEER_MENTORING, ProgramFeature.ISKUR,
				ProgramFeature.OFFICE_HOURS);
		peer = program("Akran Mentörlüğü 2027", peerCoordinator, ProgramFeature.PEER_MENTORING);
		peer.setPeerRequestsOpen(false);
		programRepository.saveAndFlush(peer);
		iskurStudent = student("Ayşe Yıldız", iskur);
		peerStudent = student("Ece Yılmaz", peer);
		iskurMentor = peerMentor("Mert Demir", iskur);
		peerMentor = peerMentor("Can Kaya", peer);
	}

	@Test
	void eachStudentSeesOnlyTheMentorsOfTheirOwnProgram() throws Exception {
		mockMvc.perform(get("/api/peer-mentoring/mentors").with(as(iskurStudent)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[*].mentorId").value(Matchers.contains(iskurMentor.getId().toString())));
		mockMvc.perform(get("/api/peer-mentoring/mentors").with(as(peerStudent)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[*].mentorId").value(Matchers.contains(peerMentor.getId().toString())));
		openRequests(peerCoordinator, peer, true).andExpect(status().isOk());

		ask(peerStudent, iskurMentor).andExpect(status().isBadRequest());
		ask(iskurStudent, peerMentor).andExpect(status().isBadRequest());
	}

	@Test
	void requestsOutsideIskurWaitForTheCoordinatorWhileIskurTakesThemAsBefore() throws Exception {
		window(iskurStudent).andExpect(jsonPath("$.open").value(true));
		ask(iskurStudent, iskurMentor).andExpect(status().isCreated());

		window(peerStudent).andExpect(jsonPath("$.open").value(false));
		ask(peerStudent, peerMentor).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(CLOSED));
		assertThat(requests.findByRequesterIdOrderByCreatedAtDesc(peerStudent.getId())).isEmpty();

		openRequests(peerCoordinator, peer, true)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.peer.requestsOpen").value(true));
		window(peerStudent).andExpect(jsonPath("$.open").value(true));
		ask(peerStudent, peerMentor).andExpect(status().isCreated());

		openRequests(peerCoordinator, peer, false).andExpect(status().isOk());
		assertThat(requests.findByRequesterIdOrderByCreatedAtDesc(peerStudent.getId()))
				.as("closing leaves what was sent").hasSize(1);
	}

	@Test
	void onlyThatProgramsCoordinatorOpensRequestsAndIskurHasNoSuchSwitch() throws Exception {
		openRequests(iskurCoordinator, peer, true).andExpect(status().isBadRequest());
		openRequests(peerStudent, peer, true).andExpect(status().is4xxClientError());
		assertThat(programRepository.findById(peer.getId()).orElseThrow().takesPeerRequests()).isFalse();

		openRequests(iskurCoordinator, iskur, false).andExpect(status().isBadRequest());
		assertThat(programRepository.findById(iskur.getId()).orElseThrow().takesPeerRequests()).isTrue();
		mockMvc.perform(get("/api/coordinator/programs/{id}", iskur.getId()).with(as(iskurCoordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.peer.requestsOpen").value(Matchers.nullValue()));
	}

	@Test
	void eachCoordinatorSeesOnlyTheirOwnProgramAndOneAccountCanRunBoth() throws Exception {
		programs(iskurCoordinator).andExpect(jsonPath("$[*].id").value(Matchers.contains(iskur.getId().toString())));
		programs(peerCoordinator).andExpect(jsonPath("$[*].id").value(Matchers.contains(peer.getId().toString())));
		mockMvc.perform(get("/api/coordinator/programs/{id}", iskur.getId()).with(as(peerCoordinator)))
				.andExpect(status().is4xxClientError());
		candidates(peerCoordinator, iskur).andExpect(status().isForbidden());

		coordinate(peer, iskurCoordinator);

		programs(iskurCoordinator).andExpect(jsonPath("$[*].id").value(Matchers.containsInAnyOrder(
				iskur.getId().toString(), peer.getId().toString())));
		candidates(iskurCoordinator, iskur).andExpect(status().isOk())
				.andExpect(jsonPath("$.mentors[*].id").value(Matchers.contains(iskurMentor.getId().toString())));
		candidates(iskurCoordinator, peer).andExpect(status().isOk())
				.andExpect(jsonPath("$.mentors[*].id").value(Matchers.contains(peerMentor.getId().toString())));
	}

	@Test
	void theCoordinatorOfAStudentsProgramCorrectsAWrongAnswerAndNobodyElseDoes() throws Exception {
		correct(peerCoordinator, iskur, iskurStudent).andExpect(status().isBadRequest());
		correct(iskurCoordinator, iskur, peerStudent).andExpect(status().isNotFound());
		correct(iskurStudent, iskur, iskurStudent).andExpect(status().is4xxClientError());
		assertThat(programOf(iskurStudent)).isEqualTo(iskur.getId());
		assertThat(programOf(peerStudent)).isEqualTo(peer.getId());

		correct(iskurCoordinator, iskur, iskurStudent).andExpect(status().isOk())
				.andExpect(jsonPath("$.toProgramId").value(peer.getId().toString()));
		assertThat(programOf(iskurStudent)).isEqualTo(peer.getId());
		correct(iskurCoordinator, peer, iskurStudent).andExpect(status().isBadRequest());
	}

	@Test
	void aCorrectedMentorStaysApprovedInTheOtherProgramAndLeavesTheOldPool() throws Exception {
		correct(iskurCoordinator, iskur, iskurMentor).andExpect(status().isOk())
				.andExpect(jsonPath("$.movedMentorRow").value(true));

		assertThat(programMentorRepository.findByProgramIdAndMentorId(peer.getId(), iskurMentor.getId())
				.orElseThrow().getStatus()).isEqualTo(ProgramMentorStatus.ACCEPTED);
		assertThat(programMentorRepository.findByProgramIdAndMentorId(iskur.getId(), iskurMentor.getId())
				.orElseThrow().getStatus()).isEqualTo(ProgramMentorStatus.REJECTED);
		mockMvc.perform(get("/api/peer-mentoring/mentors").with(as(iskurStudent)))
				.andExpect(jsonPath("$").isEmpty());
	}

	// The badge they held keeps them on the old list, where there is no answer left to correct.
	@Test
	void aCorrectedMentorIsNoLongerAStudentOnTheOldProgramsList() throws Exception {
		mockMvc.perform(post("/api/coordinator/programs/{id}/badges/awards", iskur.getId())
				.with(as(iskurCoordinator)).contentType(MediaType.APPLICATION_JSON)
				.content("{\"userId\":\"" + iskurMentor.getId() + "\"}")).andExpect(status().is2xxSuccessful());
		roster(iskurCoordinator, iskur).andExpect(studentHere(iskurMentor, true));

		correct(iskurCoordinator, iskur, iskurMentor).andExpect(status().isOk());

		roster(iskurCoordinator, iskur).andExpect(studentHere(iskurMentor, false));
	}

	private ResultActions roster(AppUser actor, Program in) throws Exception {
		return mockMvc.perform(get("/api/coordinator/programs/{id}/badges/roster", in.getId()).with(as(actor)))
				.andExpect(status().isOk());
	}

	private static ResultMatcher studentHere(AppUser person, boolean expected) {
		return jsonPath("$[?(@.userId == '" + person.getId() + "')].programStudent").value(expected);
	}

	@Test
	void openWorkKeepsAStudentWhereTheyAre() throws Exception {
		ask(iskurStudent, iskurMentor).andExpect(status().isCreated());

		correct(iskurCoordinator, iskur, iskurStudent).andExpect(status().isConflict())
				.andExpect(jsonPath("$.blockers[0].kind").value("OPEN_REQUEST"));

		assertThat(programOf(iskurStudent)).isEqualTo(iskur.getId());
	}

	@Test
	void withoutTheOtherKindRunningThereIsNothingToCorrectTo() throws Exception {
		peer.setStatus(ProgramStatus.COMPLETED);
		programRepository.saveAndFlush(peer);

		correct(iskurCoordinator, iskur, iskurStudent).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value(StudentProgramLookup.NO_STUDENT_PROGRAM));
		mockMvc.perform(get("/api/programs/student-kinds")).andExpect(status().isOk())
				.andExpect(jsonPath("$.running").value(Matchers.contains("ISKUR")));
	}

	@Test
	void aStudentFromTheOdtuLoginAnswersOnceAndJoinsThatProgram() throws Exception {
		AppUser newcomer = user("Deniz Ak", UserRole.MENTEE, null);
		newcomer.setProgramQuestionOpen(true);
		userRepository.saveAndFlush(newcomer);
		mockMvc.perform(get("/api/programs/student-kinds")).andExpect(status().isOk())
				.andExpect(jsonPath("$.running").value(Matchers.contains("ISKUR", "PEER_MENTORING")));

		mockMvc.perform(get("/api/student/program-question").with(as(newcomer)))
				.andExpect(jsonPath("$.open").value(true));
		answer(newcomer, false).andExpect(status().isOk()).andExpect(jsonPath("$.open").value(false));
		assertThat(programOf(newcomer)).isEqualTo(peer.getId());

		answer(newcomer, true).andExpect(status().isConflict());
		assertThat(programOf(newcomer)).isEqualTo(peer.getId());
	}

	@Test
	void aStudentNobodyAskedCannotPutThemselvesIntoAProgram() throws Exception {
		AppUser removed = user("Deniz Ak", UserRole.MENTEE, null);

		mockMvc.perform(get("/api/student/program-question").with(as(removed)))
				.andExpect(jsonPath("$.open").value(false));
		answer(removed, true).andExpect(status().isConflict());
		assertThat(programOf(removed)).isNull();
	}

	private ResultActions correct(AppUser actor, Program in, AppUser student) throws Exception {
		return mockMvc.perform(post("/api/coordinator/programs/{id}/students/{user}/kind-correction", in.getId(),
				student.getId()).with(as(actor)));
	}

	private ResultActions answer(AppUser student, boolean iskurStudent) throws Exception {
		return mockMvc.perform(put("/api/student/program-question").with(as(student))
				.contentType(MediaType.APPLICATION_JSON).content("{\"iskurStudent\":" + iskurStudent + "}"));
	}

	private UUID programOf(AppUser student) {
		return userRepository.findById(student.getId()).orElseThrow().getProgramId();
	}

	private ResultActions programs(AppUser actor) throws Exception {
		return mockMvc.perform(get("/api/coordinator/programs").with(as(actor))).andExpect(status().isOk());
	}

	private ResultActions candidates(AppUser actor, Program in) throws Exception {
		return mockMvc.perform(get("/api/coordinator/peer-matches/candidates")
				.param("programId", in.getId().toString()).with(as(actor)));
	}

	@Test
	void aStudentWithoutAProgramIsNotToldThatRequestsAreClosed() throws Exception {
		AppUser student = user("Deniz Ak", UserRole.MENTEE, null);
		directory(student);

		window(student).andExpect(jsonPath("$.open").value(true));
	}

	@Test
	void aRunningProgramThatTurnsIntoAPeerProgramWaitsForItsCoordinator() throws Exception {
		peer.setStatus(ProgramStatus.COMPLETED);
		programRepository.saveAndFlush(peer);
		window(iskurStudent).andExpect(jsonPath("$.open").value(true));

		mockMvc.perform(put("/api/coordinator/programs/{id}/features", iskur.getId()).with(as(admin))
				.contentType(MediaType.APPLICATION_JSON).content("{\"features\":[\"PEER_MENTORING\"]}"))
				.andExpect(status().isOk());

		window(iskurStudent).andExpect(jsonPath("$.open").value(false));
	}

	private ResultActions window(AppUser student) throws Exception {
		return mockMvc.perform(get("/api/peer-mentoring/request-window").with(as(student)))
				.andExpect(status().isOk());
	}

	private ResultActions openRequests(AppUser actor, Program in, boolean open) throws Exception {
		return mockMvc.perform(put("/api/coordinator/programs/{id}/peer-requests", in.getId()).with(as(actor))
				.contentType(MediaType.APPLICATION_JSON).content("{\"open\":" + open + "}"));
	}

	private ResultActions ask(AppUser student, AppUser mentor) throws Exception {
		MentorAvailabilitySlot slot = slot(mentor,
				Instant.now().truncatedTo(ChronoUnit.HOURS).plus(3, ChronoUnit.DAYS));
		return mockMvc.perform(post("/api/peer-mentoring/requests").with(as(student))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"mentorId":"%s","category":"CAREER_INTERNSHIP","slotId":"%s",
						"message":"Staj başvurum için yardım istiyorum."}
						""".formatted(mentor.getId(), slot.getId())));
	}

	private MentorAvailabilitySlot slot(AppUser owner, Instant startsAt) {
		MentorAvailabilitySlot slot = new MentorAvailabilitySlot();
		slot.setMentor(owner);
		slot.setStartsAt(startsAt);
		slot.setDurationMinutes(45);
		return slotRepository.saveAndFlush(slot);
	}

	private AppUser student(String name, Program in) {
		AppUser user = user(name, UserRole.MENTEE, in.getId());
		directory(user);
		return user;
	}

	/** A student of the program holding the Akran Mentoru badge's MENTOR, with a published peer profile. */
	private AppUser peerMentor(String name, Program in) {
		AppUser user = user(name, UserRole.MENTEE, in.getId());
		user.grant(UserRole.MENTOR, PermissionSource.BADGE, Instant.now());
		user = userRepository.saveAndFlush(user);
		directory(user);
		MentorProfile profile = MentorProfile.blankFor(user, 0);
		profile.getSpecialties().add(PeerTopicCategory.CAREER_INTERNSHIP.turkishLabel());
		profile.setMenteeCapacity(3);
		mentorProfileRepository.saveAndFlush(profile);
		ProgramMentor membership = new ProgramMentor();
		membership.setId(UUID.randomUUID());
		membership.setProgramId(in.getId());
		membership.setMentorId(user.getId());
		membership.setStatus(ProgramMentorStatus.ACCEPTED);
		membership.setInvitedBy(ProgramMentorInvitedBy.MENTOR);
		membership.setCreatedAt(Instant.now());
		programMentorRepository.saveAndFlush(membership);
		return user;
	}

	private void directory(AppUser user) {
		InstitutionPerson person = new InstitutionPerson("METU", UUID.randomUUID().toString());
		person.setUser(user);
		person.setStudent(true);
		person.setFullName(user.getFullName());
		person.setDepartmentName("Bilgisayar Mühendisliği");
		person.setSource(InstitutionDataSource.IMPORT);
		person.setSyncedAt(Instant.now());
		institutionPersonRepository.saveAndFlush(person);
	}

	private AppUser user(String name, UserRole role, UUID programId) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@two-programs.test");
		user.setRole(role);
		user.setProgramId(programId);
		return userRepository.saveAndFlush(user);
	}

	private Program program(String name, AppUser coordinatedBy, ProgramFeature... features) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName(name);
		created.setCreatedBy(admin.getId());
		created.setCreatedAt(Instant.now());
		created.setStatus(ProgramStatus.ACTIVE);
		created.setProgramType(ProgramType.SEMESTER);
		created.setFeatures(Set.of(features));
		created = programRepository.saveAndFlush(created);
		coordinate(created, coordinatedBy);
		programPeerCategoryRepository.saveAndFlush(new ProgramPeerCategory(created.getId(),
				PeerTopicCategory.CAREER_INTERNSHIP, admin.getId(), Instant.now()));
		return created;
	}

	private void coordinate(Program coordinated, AppUser by) {
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(coordinated.getId());
		link.setUserId(by.getId());
		link.setAddedBy(admin.getId());
		link.setCreatedAt(Instant.now());
		programCoordinatorRepository.saveAndFlush(link);
		coordinatorFeatures.saveAndFlush(new ProgramCoordinatorFeature(coordinated.getId(), by.getId(),
				ProgramFeature.PEER_MENTORING));
	}

	private static RequestPostProcessor as(AppUser user) {
		return authentication(new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "two-programs-test-uid"), null,
				List.of()));
	}
}
