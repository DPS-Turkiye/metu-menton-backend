package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.InstitutionDataSource;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingProposalStatus;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.InstitutionPerson;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingProposal;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramPeerCategory;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.InstitutionPersonRepository;
import com.dps.teknokent.repository.MeetingProposalRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.NotificationRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramPeerCategoryRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.security.AppUserPrincipal;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Yeni eşleşme: a coordinator pairs a student with a peer mentor of their program and proposes a free time of the
 * mentor's; once both students accept it, the session is booked on the match, which Akran eşleşmeleri lists as made
 * by the coordinator. Only the program's coordinators and admins may do it, and only within the program.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "app.edition=ODTU")
class CoordinatorPeerHandMatchIntegrationTest {

	private static final String MATCHES = "/api/coordinator/peer-matches";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JsonMapper jsonMapper;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private ProgramRepository programRepository;
	@Autowired
	private ProgramCoordinatorRepository programCoordinatorRepository;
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
	private OrganizationRepository organizationRepository;
	@Autowired
	private MentorshipRequestRepository mentorshipRequestRepository;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private MeetingProposalRepository meetingProposalRepository;
	@Autowired
	private NotificationRepository notificationRepository;

	private final Instant day = Instant.now().truncatedTo(ChronoUnit.HOURS).plus(Duration.ofDays(3));
	private AppUser admin;
	private AppUser coordinator;
	private AppUser otherCoordinator;
	private AppUser mentor;
	private AppUser student;
	private AppUser otherStudent;
	private Program program;
	private Program otherProgram;
	private MentorAvailabilitySlot first;
	private MentorAvailabilitySlot second;

	@BeforeEach
	void setUp() {
		admin = user("Admin Test", UserRole.ADMIN, null);
		coordinator = user("Program Koordinatörü", UserRole.COORDINATOR, null);
		otherCoordinator = user("Başka Koordinatör", UserRole.COORDINATOR, null);
		program = peerProgram("Akran Mentörlüğü 2026", coordinator);
		otherProgram = peerProgram("Başka Program", otherCoordinator);
		student = student("Ayşe Yıldız", program);
		otherStudent = student("Ece Yılmaz", otherProgram);
		mentor = peerMentor("Mert Demir", program);
		first = slot(mentor, day);
		second = slot(mentor, day.plus(Duration.ofDays(1)));
	}

	@Test
	void theCoordinatorMatchesAPairAndTheSessionIsBookedOnceBothAccept() throws Exception {
		mockMvc.perform(get(MATCHES + "/candidates").param("programId", program.getId().toString())
				.with(as(coordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.categories[0]").value("CAREER_INTERNSHIP"))
				.andExpect(jsonPath("$.students[?(@.fullName == 'Ayşe Yıldız')].activeMatches").value(0))
				.andExpect(jsonPath("$.mentors[0].fullName").value("Mert Demir"))
				.andExpect(jsonPath("$.mentors[0].categories[0]").value("CAREER_INTERNSHIP"))
				.andExpect(jsonPath("$.mentors[0].acceptingRequests").value(true))
				.andExpect(jsonPath("$..email").doesNotExist());
		slotsFor(coordinator)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(2))
				.andExpect(jsonPath("$[0].id").value(first.getId().toString()));

		JsonNode made = match(coordinator, program, student, mentor, first, false, 201);
		UUID requestId = UUID.fromString(made.get("requestId").asString());
		UUID proposalId = UUID.fromString(made.get("proposalId").asString());

		MentorshipRequest match = mentorshipRequestRepository.findById(requestId).orElseThrow();
		assertThat(match.getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		assertThat(match.getProgram().getId()).isEqualTo(program.getId());
		assertThat(match.getMatchedBy().getId()).isEqualTo(coordinator.getId());
		assertThat(match.getRequester().getId()).isEqualTo(student.getId());
		assertThat(match.getSummary()).isEqualTo("İlk görüşmede staj başvurularına bakın.");
		assertThat(titles(student)).contains("Yeni akran mentorluğu eşleşmesi");
		assertThat(titles(mentor)).contains("Yeni akran mentorluğu eşleşmesi");
		mockMvc.perform(get(MATCHES).param("programId", program.getId().toString()).with(as(coordinator)))
				.andExpect(jsonPath("$[0].requestId").value(requestId.toString()))
				.andExpect(jsonPath("$[0].matchedByCoordinator").value(true))
				.andExpect(jsonPath("$[0].proposedAt").isNotEmpty())
				.andExpect(jsonPath("$[0].sessions.length()").value(0));
		// The statistics show it as the coordinator's match, not as a request the student sent.
		mockMvc.perform(get("/api/coordinator/programs/" + program.getId() + "/statistics").with(as(coordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.summary.requestsSent").value(0))
				.andExpect(jsonPath("$.summary.requestsHandMatched").value(1))
				.andExpect(jsonPath("$.participants[?(@.fullName == 'Ayşe Yıldız')].requests.handMatched").value(1))
				.andExpect(jsonPath("$.participants[?(@.fullName == 'Ayşe Yıldız')].requests.sent").value(0));
		// The proposed time is held: nobody else is offered it.
		slotsFor(coordinator)
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].id").value(second.getId().toString()));

		mockMvc.perform(post("/api/meeting-proposals/" + proposalId + "/accept").with(as(student)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("PENDING"))
				.andExpect(jsonPath("$.mentorshipRequestId").value(requestId.toString()));
		assertThat(meetingRepository.findNotCancelledByMentorshipRequestId(requestId)).isEmpty();
		mockMvc.perform(post("/api/meeting-proposals/" + proposalId + "/accept").with(as(mentor)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("CONFIRMED"));

		Meeting session = meetingRepository.findNotCancelledByMentorshipRequestId(requestId).getFirst();
		assertThat(session.getScheduledAt()).isEqualTo(first.getStartsAt());
		assertThat(session.getDurationMinutes()).isEqualTo(45);
		assertThat(session.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		assertThat(titles(coordinator)).contains("Görüşme saati kesinleşti");
		mockMvc.perform(get(MATCHES).param("programId", program.getId().toString()).with(as(coordinator)))
				.andExpect(jsonPath("$[0].proposedAt").doesNotExist())
				.andExpect(jsonPath("$[0].sessions[0].state").value("PLANNED"));
	}

	/** Many sessions per match, one ahead at a time: "Randevu al" books the next once the current one is over. */
	@Test
	void theStudentBooksTheNextSessionOnceTheCurrentOneIsOver() throws Exception {
		JsonNode made = match(coordinator, program, student, mentor, first, false, 201);
		UUID requestId = UUID.fromString(made.get("requestId").asString());
		UUID proposalId = UUID.fromString(made.get("proposalId").asString());
		mockMvc.perform(post("/api/meeting-proposals/" + proposalId + "/accept").with(as(student)));
		mockMvc.perform(post("/api/meeting-proposals/" + proposalId + "/accept").with(as(mentor)))
				.andExpect(jsonPath("$.status").value("CONFIRMED"));

		book(requestId, second)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.message").value(
						"Bu eşleşmenin yaklaşan bir görüşmesi zaten var. Sonraki görüşmeyi, o görüşme geçtikten ya da"
								+ " iptal edildikten sonra alabilirsin."));

		Meeting held = meetingRepository.findNotCancelledByMentorshipRequestId(requestId).getFirst();
		held.moveTo(Instant.now().minus(Duration.ofHours(2)), 45);
		meetingRepository.saveAndFlush(held);

		book(requestId, second).andExpect(status().isCreated());
		assertThat(meetingRepository.findNotCancelledByMentorshipRequestId(requestId))
				.extracting(Meeting::getScheduledAt)
				.containsExactly(held.getScheduledAt(), second.getStartsAt());
		mockMvc.perform(get(MATCHES).param("programId", program.getId().toString()).with(as(coordinator)))
				.andExpect(jsonPath("$[0].sessions.length()").value(2));
	}

	private org.springframework.test.web.servlet.ResultActions book(UUID requestId, MentorAvailabilitySlot slot)
			throws Exception {
		return mockMvc.perform(post("/api/mentorship-requests/" + requestId + "/meeting").with(as(student))
				.header("Accept-Language", "tr")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"slotId\":\"" + slot.getId() + "\"}"));
	}

	@Test
	void onlyTheProgramsCoordinatorsAndAdminsMayMatch() throws Exception {
		for (AppUser outsider : List.of(otherCoordinator, student, mentor)) {
			mockMvc.perform(get(MATCHES + "/candidates").param("programId", program.getId().toString())
					.with(as(outsider))).andExpect(status().isForbidden());
			slotsFor(outsider).andExpect(status().isForbidden());
			match(outsider, program, student, mentor, first, false, 403);
		}
		assertThat(mentorshipRequestRepository.findByRequesterIdOrderByCreatedAtDesc(student.getId())).isEmpty();

		match(admin, program, student, mentor, first, false, 201);
	}

	@Test
	void aCoordinatorCannotReachAStudentOfAnotherProgramThroughTheirOwn() throws Exception {
		match(otherCoordinator, otherProgram, student, mentor, first, false, 400);
		match(coordinator, program, otherStudent, mentor, first, false, 400);
	}

	@Test
	void theRulesHoldWhateverTheScreenSends() throws Exception {
		match(coordinator, program, mentor, mentor, first, false, 400);
		matchIn(coordinator, program, student, mentor, first, PeerTopicCategory.INTERNATIONAL, false, 400);

		match(coordinator, program, student, mentor, first, false, 201);
		// One open match per pair.
		match(coordinator, program, student, mentor, second, false, 409);
	}

	@Test
	void aMentorWhoTakesNoRequestsNeedsTheCoordinatorsConfirmation() throws Exception {
		MentorProfile profile = mentorProfileRepository.findById(mentor.getId()).orElseThrow();
		profile.setAcceptingRequests(false);
		mentorProfileRepository.saveAndFlush(profile);

		match(coordinator, program, student, mentor, first, false, 409);
		match(coordinator, program, student, mentor, first, true, 201);
	}

	@Test
	void eachStudentReadsTheCategoryInTheirOwnLanguage() throws Exception {
		student.setPreferredLanguage(AppLanguage.EN);
		userRepository.saveAndFlush(student);

		match(coordinator, program, student, mentor, first, false, 201);

		assertThat(bodies(student)).anySatisfy(body -> assertThat(body)
				.contains("as your peer mentor for Careers and internships.")
				.doesNotContain("Kariyer ve Staj"));
		assertThat(bodies(mentor)).anySatisfy(body -> assertThat(body).contains("Kariyer ve Staj konusunda"));
	}

	@Test
	void aCategoryTheMentorDoesNotListNeedsConfirmationAndAFullMentorIsRefusedEvenWithIt() throws Exception {
		programPeerCategoryRepository.saveAndFlush(new ProgramPeerCategory(program.getId(),
				PeerTopicCategory.ACADEMIC_DEVELOPMENT, admin.getId(), Instant.now()));
		matchIn(coordinator, program, student, mentor, first, PeerTopicCategory.ACADEMIC_DEVELOPMENT, false, 409);
		matchIn(coordinator, program, student, mentor, first, PeerTopicCategory.ACADEMIC_DEVELOPMENT, true, 201);

		AppUser secondStudent = student("Deniz Aksoy", program);
		MentorProfile profile = mentorProfileRepository.findById(mentor.getId()).orElseThrow();
		profile.setMenteeCapacity(1);
		mentorProfileRepository.saveAndFlush(profile);
		match(coordinator, program, secondStudent, mentor, second, false, 409);
		match(coordinator, program, secondStudent, mentor, second, true, 409);

		profile.setMenteeCapacity(2);
		mentorProfileRepository.saveAndFlush(profile);
		match(coordinator, program, secondStudent, mentor, second, false, 201);
		// The coordinator's note reaches the student with the proposed time.
		assertThat(notificationRepository.findByRecipientIdOrderByCreatedAtDesc(secondStudent.getId()))
				.anySatisfy(notice -> assertThat(notice.getBody())
						.contains("Koordinatörün notu: İlk görüşmede staj başvurularına bakın."));
	}

	/** Accepting a peer request makes no mentorship, so the mentor's places are counted from the matches. */
	@Test
	void aMentorWhoseEveryPlaceIsTakenIsShownFullToStudentsAndNotRecommended() throws Exception {
		MentorProfile profile = mentorProfileRepository.findById(mentor.getId()).orElseThrow();
		profile.setMenteeCapacity(1);
		mentorProfileRepository.saveAndFlush(profile);
		AppUser looking = student("Deniz Aksoy", program);
		recommendedTo(looking).andExpect(jsonPath("$.mentors.length()").value(1));

		acceptedRequest(student, mentor);

		recommendedTo(looking).andExpect(jsonPath("$.mentors.length()").value(0));
		mockMvc.perform(get("/api/peer-mentoring/mentors").with(as(looking)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].capacityFull").value(true));
		mockMvc.perform(get("/api/peer-mentoring/mentors/" + mentor.getId()).with(as(looking)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.capacityFull").value(true));
		mockMvc.perform(get(MATCHES + "/candidates").param("programId", program.getId().toString())
				.with(as(coordinator)))
				.andExpect(jsonPath("$.mentors[0].activeMentees").value(1));
	}

	private org.springframework.test.web.servlet.ResultActions recommendedTo(AppUser looking) throws Exception {
		return mockMvc.perform(get("/api/peer-mentoring/match")
				.param("category", PeerTopicCategory.CAREER_INTERNSHIP.name()).with(as(looking)))
				.andExpect(status().isOk());
	}

	@Test
	void endingSomethingThatIsNotAPeerMatchFindsNothing() throws Exception {
		end(coordinator, UUID.randomUUID()).andExpect(status().isNotFound());
	}

	@Test
	void aTimeTheStudentAlreadyHasASessionAtIsRefused() throws Exception {
		AppUser otherMentor = peerMentor("Can Kaya", program);
		MentorshipRequest existing = acceptedRequest(student, otherMentor);
		Meeting busy = new Meeting();
		busy.setOrganization(existing.getOrganization());
		busy.setMentor(otherMentor);
		busy.setMentorshipRequest(existing);
		busy.setScheduledAt(first.getStartsAt().plus(Duration.ofMinutes(15)));
		busy.setDurationMinutes(45);
		busy.setStatus(MeetingStatus.SCHEDULED);
		meetingRepository.saveAndFlush(busy);

		slotsFor(coordinator)
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].id").value(second.getId().toString()));
		match(coordinator, program, student, mentor, first, false, 409);
	}

	@Test
	void aDeclinedTimeLeavesTheMatchWithoutASessionAndAStudentMaySuggestAnother() throws Exception {
		JsonNode made = match(coordinator, program, student, mentor, first, false, 201);
		UUID requestId = UUID.fromString(made.get("requestId").asString());
		UUID proposalId = UUID.fromString(made.get("proposalId").asString());

		mockMvc.perform(post("/api/meeting-proposals/" + proposalId + "/decline").with(as(mentor))
				.contentType(MediaType.APPLICATION_JSON).content("{\"reason\":null}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("DECLINED"));
		assertThat(meetingRepository.findNotCancelledByMentorshipRequestId(requestId)).isEmpty();
		assertThat(titles(student)).contains("Görüşme önerisi reddedildi");
		assertThat(titles(coordinator)).contains("Görüşme önerisi reddedildi");

		// Both of the mentor's times are open to the pair again; a stranger sees none and can't suggest one.
		mockMvc.perform(get("/api/peer-mentoring/requests/" + requestId + "/proposals/slots").with(as(student)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(2));
		mockMvc.perform(get("/api/peer-mentoring/requests/" + requestId + "/proposals/slots").with(as(otherStudent)))
				.andExpect(status().isNotFound());
		suggest(otherStudent, requestId, second).andExpect(status().isNotFound());
		suggest(student, requestId, second).andExpect(status().isNoContent());
		MeetingProposal suggested = meetingProposalRepository
				.findByMentorshipRequestIdAndStatus(requestId, MeetingProposalStatus.PENDING).getFirst();
		assertThat(suggested.getTeamAcceptedAt()).isNotNull();
		assertThat(suggested.getMentorAcceptedAt()).isNull();
		assertThat(titles(mentor)).contains("Yeni görüşme saati önerisi");
		// The suggested time is held, so it is not offered again.
		mockMvc.perform(get("/api/peer-mentoring/requests/" + requestId + "/proposals/slots").with(as(mentor)))
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].id").value(first.getId().toString()));

		mockMvc.perform(post("/api/meeting-proposals/" + suggested.getId() + "/accept").with(as(mentor)))
				.andExpect(jsonPath("$.status").value("CONFIRMED"));
		assertThat(meetingRepository.findNotCancelledByMentorshipRequestId(requestId)).singleElement()
				.extracting(Meeting::getScheduledAt).isEqualTo(second.getStartsAt());
	}

	@Test
	void theCoordinatorEndsAMatchOfTheirProgramAndBothStudentsHear() throws Exception {
		JsonNode made = match(coordinator, program, student, mentor, first, false, 201);
		UUID requestId = UUID.fromString(made.get("requestId").asString());

		end(otherCoordinator, requestId).andExpect(status().isForbidden());
		end(coordinator, requestId).andExpect(status().isNoContent());

		MentorshipRequest ended = mentorshipRequestRepository.findById(requestId).orElseThrow();
		assertThat(ended.getStatus()).isEqualTo(MentorshipRequestStatus.CANCELLED);
		assertThat(ended.getCancelledBy().getId()).isEqualTo(coordinator.getId());
		assertThat(meetingProposalRepository.existsByMentorshipRequestIdAndStatus(requestId,
				MeetingProposalStatus.PENDING)).isFalse();
		assertThat(titles(student)).contains("Akran mentorluğu koordinatör tarafından sonlandırıldı");
		assertThat(titles(mentor)).contains("Akran mentorluğu koordinatör tarafından sonlandırıldı");
		mockMvc.perform(get(MATCHES).param("programId", program.getId().toString()).with(as(coordinator)))
				.andExpect(jsonPath("$[0].ended").value(true))
				.andExpect(jsonPath("$[0].proposedAt").doesNotExist());
		// The freed time is the mentor's to give again.
		slotsFor(coordinator).andExpect(jsonPath("$.length()").value(2));
	}

	private org.springframework.test.web.servlet.ResultActions slotsFor(AppUser actor) throws Exception {
		return mockMvc.perform(get(MATCHES + "/slots").param("programId", program.getId().toString())
				.param("mentorId", mentor.getId().toString()).param("studentId", student.getId().toString())
				.with(as(actor)));
	}

	private org.springframework.test.web.servlet.ResultActions suggest(AppUser actor, UUID requestId,
			MentorAvailabilitySlot slot) throws Exception {
		return mockMvc.perform(post("/api/peer-mentoring/requests/" + requestId + "/proposals").with(as(actor))
				.contentType(MediaType.APPLICATION_JSON).content("{\"slotId\":\"" + slot.getId() + "\"}"));
	}

	private org.springframework.test.web.servlet.ResultActions end(AppUser actor, UUID requestId) throws Exception {
		return mockMvc.perform(post(MATCHES + "/" + requestId + "/end").with(as(actor))
				.contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Yanlış eşleşme\"}"));
	}

	private JsonNode match(AppUser actor, Program in, AppUser mentee, AppUser peerMentor, MentorAvailabilitySlot slot,
			boolean override, int expectedStatus) throws Exception {
		return matchIn(actor, in, mentee, peerMentor, slot, PeerTopicCategory.CAREER_INTERNSHIP, override,
				expectedStatus);
	}

	private JsonNode matchIn(AppUser actor, Program in, AppUser mentee, AppUser peerMentor,
			MentorAvailabilitySlot slot, PeerTopicCategory category, boolean override, int expectedStatus)
			throws Exception {
		String body = """
				{"programId":"%s","studentId":"%s","mentorId":"%s","category":"%s","slotId":"%s",
				"note":"İlk görüşmede staj başvurularına bakın.","override":%s}
				""".formatted(in.getId(), mentee.getId(), peerMentor.getId(), category, slot.getId(), override);
		String response = mockMvc.perform(post(MATCHES).with(as(actor)).contentType(MediaType.APPLICATION_JSON)
				.content(body))
				.andExpect(status().is(expectedStatus))
				.andReturn().getResponse().getContentAsString();
		return jsonMapper.readTree(response);
	}

	private List<String> titles(AppUser reader) {
		return notificationRepository.findByRecipientIdOrderByCreatedAtDesc(reader.getId()).stream()
				.map(Notification::getTitle)
				.toList();
	}

	private List<String> bodies(AppUser reader) {
		return notificationRepository.findByRecipientIdOrderByCreatedAtDesc(reader.getId()).stream()
				.map(Notification::getBody)
				.toList();
	}

	private MentorshipRequest acceptedRequest(AppUser requester, AppUser peerMentor) {
		Organization team = new Organization();
		team.setName(requester.getFullName());
		team.setPersonal(true);
		team.setFounder(requester);
		team = organizationRepository.saveAndFlush(team);
		requester.setOrganization(team);
		userRepository.saveAndFlush(requester);
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(requester);
		request.setMentor(peerMentor);
		request.setOrganization(team);
		request.setProgram(program);
		request.setRequestedForName(requester.getFullName());
		request.setSupportArea(PeerTopicCategory.CAREER_INTERNSHIP.name());
		request.setSummary("Staj");
		request.setUrgency(MentorshipRequestUrgency.NOT_URGENT);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		return mentorshipRequestRepository.saveAndFlush(request);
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
		user.setEmail(UUID.randomUUID() + "@hand-match.test");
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
		programPeerCategoryRepository.saveAndFlush(new ProgramPeerCategory(created.getId(),
				PeerTopicCategory.CAREER_INTERNSHIP, admin.getId(), Instant.now()));
		return created;
	}

	private static RequestPostProcessor as(AppUser user) {
		return authentication(new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "hand-match-test-uid"), null,
				List.of()));
	}
}
