package com.dps.teknokent.integration;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.BadgeCode;
import com.dps.teknokent.domain.BadgeSource;
import com.dps.teknokent.domain.BadgeStatus;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.PrismDecision;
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
import com.dps.teknokent.entity.PrismTrainingLink;
import com.dps.teknokent.entity.PrismTrainingReview;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramPeerCategory;
import com.dps.teknokent.entity.TrainingAttempt;
import com.dps.teknokent.entity.TrainingModule;
import com.dps.teknokent.entity.TrainingProgress;
import com.dps.teknokent.entity.TrainingQuestion;
import com.dps.teknokent.entity.UserBadge;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.PrismTrainingLinkRepository;
import com.dps.teknokent.repository.PrismTrainingReviewRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramPeerCategoryRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.TrainingAttemptRepository;
import com.dps.teknokent.repository.TrainingModuleRepository;
import com.dps.teknokent.repository.TrainingProgressRepository;
import com.dps.teknokent.repository.TrainingQuestionRepository;
import com.dps.teknokent.repository.UserBadgeRepository;
import com.dps.teknokent.service.ProgramPeerCategoryService;
import com.dps.teknokent.util.MeetingSlotTimes;

/**
 * Launching a semester rolls the running one over (Hocam): it is completed, its accounts move, its Akran mentors keep
 * a gate badge and an accepted row, and a reviewed training stays reviewed. Only the admin previews or launches.
 */
@SpringBootTest(properties = "app.edition=ODTU")
@AutoConfigureMockMvc
@Transactional
class SemesterLaunchIntegrationTest {

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private AppUserRepository appUsers;
	@Autowired
	private ProgramRepository programs;
	@Autowired
	private ProgramCoordinatorRepository programCoordinators;
	@Autowired
	private ProgramMentorRepository programMentors;
	@Autowired
	private UserBadgeRepository badges;
	@Autowired
	private PrismTrainingReviewRepository prismReviews;
	@Autowired
	private ProgramPeerCategoryRepository peerCategories;
	@Autowired
	private ProgramPeerCategoryService peerCategoryService;
	@Autowired
	private TrainingModuleRepository trainingModules;
	@Autowired
	private TrainingQuestionRepository trainingQuestions;
	@Autowired
	private PrismTrainingLinkRepository prismLinks;
	@Autowired
	private MentorProfileRepository mentorProfiles;
	@Autowired
	private TrainingProgressRepository trainingProgress;
	@Autowired
	private TrainingAttemptRepository trainingAttempts;
	@Autowired
	private OrganizationRepository organizations;
	@Autowired
	private MentorshipRequestRepository mentorshipRequests;
	@Autowired
	private MeetingRepository meetings;

	private AppUser admin;
	private AppUser coordinator;
	private Program fall;
	private Program spring;

	@BeforeEach
	void setUp() {
		admin = account(UserRole.ADMIN, "Türkan Kaya", UserAccountStatus.APPROVED, null);
		coordinator = account(UserRole.COORDINATOR, "Elif Demir", UserAccountStatus.APPROVED, null);
		fall = semester("2026 Güz", ProgramStatus.ACTIVE);
		spring = semester("2027 Bahar", ProgramStatus.DRAFT);
		coordinatorOf(fall);
		coordinatorOf(spring);
	}

	@Test
	void theAdminSeesWhatALaunchWillMoveAndACoordinatorDoesNot() throws Exception {
		account(UserRole.MENTEE, "Ayşe Yılmaz", UserAccountStatus.APPROVED, fall);
		account(UserRole.MENTEE, "Can Er", UserAccountStatus.PENDING, fall);
		account(UserRole.MENTEE, "Silinmiş", UserAccountStatus.DELETED, fall);
		AppUser mentor = account(UserRole.MENTEE, "Deniz Ak", UserAccountStatus.APPROVED, fall);
		gate(mentor, fall);

		call(get("/api/coordinator/programs/{id}/launch-preview", spring.getId()), admin)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.previous.id").value(fall.getId().toString()))
				.andExpect(jsonPath("$.previous.name").value("2026 Güz"))
				.andExpect(jsonPath("$.students").value(3))
				.andExpect(jsonPath("$.peerMentors").value(1));
		call(get("/api/coordinator/programs/{id}/launch-preview", spring.getId()), coordinator)
				.andExpect(status().isForbidden());
	}

	@Test
	void launchingCompletesTheRunningSemesterAndMovesItsPeopleWithoutRetraining() throws Exception {
		AppUser student = account(UserRole.MENTEE, "Ayşe Yılmaz", UserAccountStatus.APPROVED, fall);
		AppUser pending = account(UserRole.MENTEE, "Can Er", UserAccountStatus.PENDING, fall);
		AppUser deleted = account(UserRole.MENTEE, "Silinmiş", UserAccountStatus.DELETED, fall);
		AppUser mentor = account(UserRole.MENTEE, "Deniz Ak", UserAccountStatus.APPROVED, fall);
		AppUser oldMentor = account(UserRole.MENTEE, "Ece Su", UserAccountStatus.APPROVED, null);
		gate(mentor, fall);
		acceptedRow(oldMentor, fall);
		reviewed(student, fall);

		call(post("/api/coordinator/programs/{id}/launch", spring.getId()), admin).andExpect(status().isOk());

		assertThat(programs.findById(fall.getId()).orElseThrow().getStatus()).isEqualTo(ProgramStatus.COMPLETED);
		assertThat(programs.findById(spring.getId()).orElseThrow().getStatus()).isEqualTo(ProgramStatus.ACTIVE);
		assertThat(appUsers.findById(student.getId()).orElseThrow().getProgramId()).isEqualTo(spring.getId());
		assertThat(appUsers.findById(pending.getId()).orElseThrow().getProgramId()).isEqualTo(spring.getId());
		assertThat(appUsers.findById(deleted.getId()).orElseThrow().getProgramId()).isEqualTo(fall.getId());
		assertThat(badges.findFirstByUserIdAndBadgeCodeAndProgramIdAndStatus(mentor.getId(), BadgeCode.PEER_MENTOR,
				spring.getId(), BadgeStatus.ACTIVE)).isPresent();
		assertThat(badges.findFirstByUserIdAndBadgeCodeAndProgramIdAndStatus(mentor.getId(), BadgeCode.PEER_MENTOR,
				fall.getId(), BadgeStatus.ACTIVE)).as("the old award stays as history").isPresent();
		assertThat(programMentors.findByProgramIdAndMentorId(spring.getId(), mentor.getId()).orElseThrow().getStatus())
				.isEqualTo(ProgramMentorStatus.ACCEPTED);
		assertThat(programMentors.findByProgramIdAndMentorId(spring.getId(), oldMentor.getId()).orElseThrow()
				.getStatus()).isEqualTo(ProgramMentorStatus.ACCEPTED);
		assertThat(programMentors.findByProgramIdAndMentorId(fall.getId(), oldMentor.getId())).isPresent();
		assertThat(prismReviews.findByProgramIdAndUserId(spring.getId(), student.getId()).orElseThrow().getDecision())
				.isEqualTo(PrismDecision.APPROVED);
	}

	@Test
	void theOldSetupCarriesOverWhereTheDraftHasNoneSoCarriedMentorsStayFindable() throws Exception {
		AppUser mentor = account(UserRole.MENTEE, "Deniz Ak", UserAccountStatus.APPROVED, fall);
		gate(mentor, fall);
		MentorProfile profile = MentorProfile.blankFor(mentor, 0);
		profile.setSpecialties(new ArrayList<>(List.of("CAREER_INTERNSHIP", "Teknik ve Dijital Beceriler")));
		mentorProfiles.saveAndFlush(profile);
		peerCategories.saveAndFlush(new ProgramPeerCategory(fall.getId(), PeerTopicCategory.CAREER_INTERNSHIP,
				coordinator.getId(), Instant.now()));
		peerCategories.saveAndFlush(new ProgramPeerCategory(fall.getId(), PeerTopicCategory.TECHNICAL_DIGITAL,
				coordinator.getId(), Instant.now()));
		TrainingModule module = trainingModule(fall, 2);
		question(module, 2, 1);
		question(module, 2, 2);
		question(module, 1, 1);
		PrismTrainingLink link = new PrismTrainingLink();
		link.setProgramId(fall.getId());
		link.setUrl("https://prism.example/egitim");
		link.setUpdatedAt(Instant.now());
		prismLinks.saveAndFlush(link);

		call(post("/api/coordinator/programs/{id}/launch", spring.getId()), admin).andExpect(status().isOk());

		Set<PeerTopicCategory> active = peerCategoryService.activeIn(List.of(spring.getId()));
		assertThat(active).containsExactlyInAnyOrder(PeerTopicCategory.CAREER_INTERNSHIP,
				PeerTopicCategory.TECHNICAL_DIGITAL);
		assertThat(profile.getSpecialties().stream().map(PeerTopicCategory::fromText).toList())
				.as("every carried mentor's categories resolve in the new semester").allMatch(active::contains);
		TrainingModule copied = trainingModules.findByProgramId(spring.getId()).orElseThrow();
		assertThat(copied.getVideoId()).isEqualTo(module.getVideoId());
		assertThat(trainingQuestions.findByModuleIdAndVersionOrderByPositionAsc(copied.getId(), 2)).hasSize(2);
		assertThat(prismLinks.findById(spring.getId()).orElseThrow().getUrl())
				.isEqualTo("https://prism.example/egitim");
		assertThat(peerCategories.findByProgramId(fall.getId())).as("the old setup stays").hasSize(2);
	}

	@Test
	void aMentorWhoseGateWasRevokedOrRanOutOrWhoIsNotApprovedStaysBehind() throws Exception {
		AppUser revoked = account(UserRole.MENTEE, "Geri Alınan", UserAccountStatus.APPROVED, null);
		UserBadge revokedGate = gate(revoked, fall);
		revokedGate.setStatus(BadgeStatus.REVOKED);
		revokedGate.setRevokedAt(Instant.now());
		badges.saveAndFlush(revokedGate);
		AppUser expired = account(UserRole.MENTEE, "Süresi Dolan", UserAccountStatus.APPROVED, null);
		UserBadge expiredGate = gate(expired, fall);
		expiredGate.setExpiresAt(Instant.now().minusSeconds(60));
		badges.saveAndFlush(expiredGate);
		AppUser pending = account(UserRole.MENTEE, "Bekleyen", UserAccountStatus.PENDING, null);
		gate(pending, fall);
		AppUser live = account(UserRole.MENTEE, "Deniz Ak", UserAccountStatus.APPROVED, null);
		gate(live, fall);

		call(get("/api/coordinator/programs/{id}/launch-preview", spring.getId()), admin)
				.andExpect(jsonPath("$.peerMentors").value(1));
		call(post("/api/coordinator/programs/{id}/launch", spring.getId()), admin).andExpect(status().isOk());

		assertThat(programMentors.findByProgramIdAndMentorId(spring.getId(), live.getId())).isPresent();
		for (AppUser left : List.of(revoked, expired, pending)) {
			assertThat(programMentors.findByProgramIdAndMentorId(spring.getId(), left.getId())).isEmpty();
			assertThat(badges.findFirstByUserIdAndBadgeCodeAndProgramIdAndStatus(left.getId(), BadgeCode.PEER_MENTOR,
					spring.getId(), BadgeStatus.ACTIVE)).isEmpty();
		}
	}

	@Test
	void aCopiedTrainingKeepsTheVideoWatchedAndTheQuizTries() throws Exception {
		AppUser student = account(UserRole.MENTEE, "Ayşe Yılmaz", UserAccountStatus.APPROVED, fall);
		TrainingModule module = trainingModule(fall, 1);
		TrainingProgress watched = new TrainingProgress();
		watched.setId(UUID.randomUUID());
		watched.setModuleId(module.getId());
		watched.setUserId(student.getId());
		watched.setVersion(1);
		watched.setVideoCompletedAt(Instant.now());
		trainingProgress.saveAndFlush(watched);
		TrainingAttempt attempt = new TrainingAttempt();
		attempt.setId(UUID.randomUUID());
		attempt.setModuleId(module.getId());
		attempt.setUserId(student.getId());
		attempt.setVersion(1);
		attempt.setScore(3);
		attempt.setAnswers("[1,2,3]");
		attempt.setSubmittedAt(Instant.now());
		trainingAttempts.saveAndFlush(attempt);

		call(post("/api/coordinator/programs/{id}/launch", spring.getId()), admin).andExpect(status().isOk());

		UUID copied = trainingModules.findByProgramId(spring.getId()).orElseThrow().getId();
		assertThat(trainingProgress.findByModuleId(copied)).singleElement()
				.satisfies(progress -> assertThat(progress.getUserId()).isEqualTo(student.getId()));
		assertThat(trainingAttempts.findByModuleId(copied)).hasSize(1);
	}

	@Test
	void whatTheCoordinatorAlreadySetInTheDraftIsKept() throws Exception {
		peerCategories.saveAndFlush(new ProgramPeerCategory(fall.getId(), PeerTopicCategory.CAREER_INTERNSHIP,
				coordinator.getId(), Instant.now()));
		peerCategories.saveAndFlush(new ProgramPeerCategory(spring.getId(), PeerTopicCategory.CAMPUS_LIFE,
				coordinator.getId(), Instant.now()));
		TrainingModule own = trainingModule(spring, 1);
		trainingModule(fall, 3);

		call(post("/api/coordinator/programs/{id}/launch", spring.getId()), admin).andExpect(status().isOk());

		assertThat(peerCategoryService.activeIn(List.of(spring.getId())))
				.containsExactly(PeerTopicCategory.CAMPUS_LIFE);
		assertThat(trainingModules.findByProgramId(spring.getId()).orElseThrow().getId()).isEqualTo(own.getId());
	}

	@Test
	void theFirstSemesterLaunchesWithNothingToMove() throws Exception {
		fall.setStatus(ProgramStatus.COMPLETED);
		programs.saveAndFlush(fall);

		call(get("/api/coordinator/programs/{id}/launch-preview", spring.getId()), admin)
				.andExpect(jsonPath("$.previous").isEmpty())
				.andExpect(jsonPath("$.students").value(0));
		call(post("/api/coordinator/programs/{id}/launch", spring.getId()), admin).andExpect(status().isOk());

		assertThat(programs.findById(spring.getId()).orElseThrow().getStatus()).isEqualTo(ProgramStatus.ACTIVE);
	}

	@Test
	void twoRunningSemestersAreSortedOutBeforeALaunchNotGuessed() throws Exception {
		semester("2026 Yaz", ProgramStatus.ACTIVE);
		AppUser student = account(UserRole.MENTEE, "Ayşe Yılmaz", UserAccountStatus.APPROVED, fall);

		call(post("/api/coordinator/programs/{id}/launch", spring.getId()), admin)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("SEVERAL_RUNNING_SEMESTERS"));

		assertThat(programs.findById(spring.getId()).orElseThrow().getStatus()).isEqualTo(ProgramStatus.DRAFT);
		assertThat(programs.findById(fall.getId()).orElseThrow().getStatus()).isEqualTo(ProgramStatus.ACTIVE);
		assertThat(appUsers.findById(student.getId()).orElseThrow().getProgramId()).isEqualTo(fall.getId());
	}

	@Test
	void aPeerSemesterOutsideIskurStartsNextToTheRunningIskurOneAndLeavesItUntouched() throws Exception {
		AppUser student = account(UserRole.MENTEE, "Ayşe Yılmaz", UserAccountStatus.APPROVED, fall);
		AppUser mentor = account(UserRole.MENTEE, "Deniz Ak", UserAccountStatus.APPROVED, fall);
		gate(mentor, fall);
		peerCategories.saveAndFlush(new ProgramPeerCategory(fall.getId(), PeerTopicCategory.CAREER_INTERNSHIP,
				coordinator.getId(), Instant.now()));
		Program peer = peerSemester("Akran Mentörlüğü 2027", ProgramStatus.DRAFT);

		call(get("/api/coordinator/programs/{id}/launch-preview", peer.getId()), admin)
				.andExpect(jsonPath("$.previous").isEmpty())
				.andExpect(jsonPath("$.students").value(0))
				.andExpect(jsonPath("$.peerMentors").value(0));
		call(post("/api/coordinator/programs/{id}/launch", peer.getId()), admin).andExpect(status().isOk());

		assertThat(programs.findById(peer.getId()).orElseThrow().getStatus()).isEqualTo(ProgramStatus.ACTIVE);
		assertThat(programs.findById(fall.getId()).orElseThrow().getStatus()).isEqualTo(ProgramStatus.ACTIVE);
		assertThat(programs.findById(peer.getId()).orElseThrow().takesPeerRequests())
				.as("mentors first: requests wait for the coordinator").isFalse();
		assertThat(programs.findById(fall.getId()).orElseThrow().takesPeerRequests()).isTrue();
		assertThat(appUsers.findById(student.getId()).orElseThrow().getProgramId()).isEqualTo(fall.getId());
		assertThat(appUsers.findById(mentor.getId()).orElseThrow().getProgramId()).isEqualTo(fall.getId());
		assertThat(programMentors.findByProgramIdOrderByCreatedAtAsc(peer.getId())).isEmpty();
		assertThat(peerCategories.findByProgramId(peer.getId())).isEmpty();
	}

	@Test
	void withBothKindsRunningANewSemesterTakesOverOnlyFromItsOwnKind() throws Exception {
		Program peer = peerSemester("Akran Mentörlüğü 2027", ProgramStatus.ACTIVE);
		AppUser iskurStudent = account(UserRole.MENTEE, "Ayşe Yılmaz", UserAccountStatus.APPROVED, fall);
		AppUser peerStudent = account(UserRole.MENTEE, "Can Er", UserAccountStatus.APPROVED, peer);

		call(post("/api/coordinator/programs/{id}/launch", spring.getId()), admin).andExpect(status().isOk());

		assertThat(programs.findById(fall.getId()).orElseThrow().getStatus()).isEqualTo(ProgramStatus.COMPLETED);
		assertThat(programs.findById(peer.getId()).orElseThrow().getStatus()).isEqualTo(ProgramStatus.ACTIVE);
		assertThat(appUsers.findById(iskurStudent.getId()).orElseThrow().getProgramId()).isEqualTo(spring.getId());
		assertThat(appUsers.findById(peerStudent.getId()).orElseThrow().getProgramId()).isEqualTo(peer.getId());

		Program nextPeer = peerSemester("Akran Mentörlüğü 2027 Güz", ProgramStatus.DRAFT);
		call(post("/api/coordinator/programs/{id}/launch", nextPeer.getId()), admin).andExpect(status().isOk());

		assertThat(programs.findById(peer.getId()).orElseThrow().getStatus()).isEqualTo(ProgramStatus.COMPLETED);
		assertThat(programs.findById(spring.getId()).orElseThrow().getStatus()).isEqualTo(ProgramStatus.ACTIVE);
		assertThat(appUsers.findById(peerStudent.getId()).orElseThrow().getProgramId()).isEqualTo(nextPeer.getId());
		assertThat(programs.findById(nextPeer.getId()).orElseThrow().takesPeerRequests())
				.as("the last one was open, so the next one is").isTrue();
	}

	@Test
	void aFinishedSemesterKeepsItsSessionsAndTheNewOneStartsWithNone() throws Exception {
		AppUser student = account(UserRole.MENTEE, "Ayşe Yılmaz", UserAccountStatus.APPROVED, fall);
		AppUser mentor = account(UserRole.MENTEE, "Deniz Ak", UserAccountStatus.APPROVED, fall);
		gate(mentor, fall);
		Meeting fallSession = heldSession(student, mentor, fall, Duration.ofDays(2));
		expectOnlySession(fall, fallSession);

		call(post("/api/coordinator/programs/{id}/launch", spring.getId()), admin).andExpect(status().isOk());

		expectOnlySession(fall, fallSession);
		expectNoSession(spring);

		// The same student and mentor go on in the new semester: each semester lists its own session only.
		Meeting springSession = heldSession(student, mentor, spring, Duration.ofDays(1));
		expectOnlySession(fall, fallSession);
		expectOnlySession(spring, springSession);
	}

	@Test
	void aFinishedSemesterWithNobodyLeftInItStillShowsItsSessionTotals() throws Exception {
		AppUser student = account(UserRole.MENTEE, "Ayşe Yılmaz", UserAccountStatus.APPROVED, fall);
		AppUser mentor = account(UserRole.MENTEE, "Deniz Ak", UserAccountStatus.APPROVED, fall);
		Meeting session = heldSession(student, mentor, fall, Duration.ofDays(2));

		call(post("/api/coordinator/programs/{id}/launch", spring.getId()), admin).andExpect(status().isOk());

		statistics(fall)
				.andExpect(jsonPath("$.participants").isEmpty())
				.andExpect(jsonPath("$.summary.totalParticipants").value(0))
				.andExpect(jsonPath("$.summary.requestsAccepted").value(1))
				.andExpect(jsonPath("$.summary.totalMinutes").value(45));
		expectOnlySession(fall, session);
	}

	@Test
	void onlyTheAdminLaunches() throws Exception {
		AppUser student = account(UserRole.MENTEE, "Ayşe Yılmaz", UserAccountStatus.APPROVED, fall);

		call(post("/api/coordinator/programs/{id}/launch", spring.getId()), coordinator)
				.andExpect(status().isForbidden());

		assertThat(programs.findById(spring.getId()).orElseThrow().getStatus()).isEqualTo(ProgramStatus.DRAFT);
		assertThat(appUsers.findById(student.getId()).orElseThrow().getProgramId()).isEqualTo(fall.getId());
	}

	private void expectOnlySession(Program program, Meeting session) throws Exception {
		sessionList("/sessions", program)
				.andExpect(jsonPath("$.mentors.length()").value(1))
				.andExpect(jsonPath("$.mentors[0].sessions").value(1))
				.andExpect(jsonPath("$.students.length()").value(1));
		sessionList("/peer-sessions", program)
				.andExpect(jsonPath("$.sessions.totalElements").value(1))
				.andExpect(jsonPath("$.sessions.content[0].meetingId").value(session.getId().toString()));
		statistics(program).andExpect(jsonPath("$.summary.sessionsHeld").value(1));
	}

	private void expectNoSession(Program program) throws Exception {
		sessionList("/sessions", program)
				.andExpect(jsonPath("$.mentors").isEmpty())
				.andExpect(jsonPath("$.students").isEmpty());
		sessionList("/peer-sessions", program).andExpect(jsonPath("$.sessions.totalElements").value(0));
		statistics(program).andExpect(jsonPath("$.summary.sessionsHeld").value(0));
	}

	private ResultActions sessionList(String path, Program program) throws Exception {
		LocalDate today = LocalDate.now(MeetingSlotTimes.APP_ZONE);
		return call(get("/api/coordinator/programs/{id}" + path, program.getId())
				.param("from", today.minusDays(7).toString())
				.param("to", today.toString()), admin)
				.andExpect(status().isOk());
	}

	private ResultActions statistics(Program program) throws Exception {
		return call(get("/api/coordinator/programs/{id}/statistics", program.getId()), admin)
				.andExpect(status().isOk());
	}

	/** A session the mentor marked as held, booked on the student's request and filed under their personal team. */
	private Meeting heldSession(AppUser student, AppUser mentor, Program program, Duration ago) {
		if (student.getOrganization() == null) {
			Organization personal = new Organization();
			personal.setName(student.getFullName());
			personal.setPersonal(true);
			student.setOrganization(organizations.saveAndFlush(personal));
			appUsers.saveAndFlush(student);
		}
		Instant startedAt = Instant.now().minus(ago);
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(student);
		request.setMentor(mentor);
		request.setOrganization(student.getOrganization());
		request.setProgram(program);
		request.setRequestedForName(student.getFullName());
		request.setSupportArea(PeerTopicCategory.CAREER_INTERNSHIP.name());
		request.setSummary("Staj başvurusu");
		request.setUrgency(MentorshipRequestUrgency.NOT_URGENT);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.IN_PERSON);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		request.setAcceptedAt(startedAt);
		Meeting session = new Meeting();
		session.setOrganization(student.getOrganization());
		session.setMentor(mentor);
		session.setMentorshipRequest(mentorshipRequests.saveAndFlush(request));
		session.setScheduledAt(startedAt);
		session.setDurationMinutes(45);
		session.setStatus(MeetingStatus.SCHEDULED);
		session.setHeldConfirmedAt(startedAt);
		return meetings.saveAndFlush(session);
	}

	private ResultActions call(MockHttpServletRequestBuilder builder, AppUser actor) throws Exception {
		return mockMvc.perform(builder.param("actorId", actor.getId().toString())
				.with(signedInAs(actor)));
	}

	private AppUser account(UserRole role, String name, UserAccountStatus status, Program program) {
		AppUser account = new AppUser();
		account.setFullName(name);
		account.setEmail(UUID.randomUUID() + "@semester-launch.test");
		account.setRole(role);
		account.setStatus(status);
		account.setProgramId(program == null ? null : program.getId());
		return appUsers.saveAndFlush(account);
	}

	private Program semester(String name, ProgramStatus status) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName(name);
		created.setProgramType(ProgramType.SEMESTER);
		created.setFeatures(EnumSet.allOf(ProgramFeature.class));
		created.setCreatedBy(admin.getId());
		created.setCreatedAt(Instant.now());
		created.setStatus(status);
		return programs.saveAndFlush(created);
	}

	private Program peerSemester(String name, ProgramStatus status) {
		Program created = semester(name, status);
		created.setFeatures(EnumSet.of(ProgramFeature.PEER_MENTORING));
		coordinatorOf(created);
		return programs.saveAndFlush(created);
	}

	private void coordinatorOf(Program coordinated) {
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(coordinated.getId());
		link.setUserId(coordinator.getId());
		link.setAddedBy(admin.getId());
		link.setCreatedAt(Instant.now());
		programCoordinators.saveAndFlush(link);
	}

	private UserBadge gate(AppUser holder, Program program) {
		UserBadge award = new UserBadge();
		award.setId(UUID.randomUUID());
		award.setUserId(holder.getId());
		award.setBadgeCode(BadgeCode.PEER_MENTOR);
		award.setProgramId(program.getId());
		award.setStatus(BadgeStatus.ACTIVE);
		award.setSource(BadgeSource.COORDINATOR);
		award.setAwardedAt(Instant.now());
		award.setAwardedBy(coordinator.getId());
		UserBadge saved = badges.saveAndFlush(award);
		acceptedRow(holder, program);
		return saved;
	}

	private void acceptedRow(AppUser mentor, Program program) {
		ProgramMentor row = new ProgramMentor();
		row.setId(UUID.randomUUID());
		row.setProgramId(program.getId());
		row.setMentorId(mentor.getId());
		row.setStatus(ProgramMentorStatus.ACCEPTED);
		row.setInvitedBy(ProgramMentorInvitedBy.COORDINATOR);
		row.setCreatedAt(Instant.now());
		programMentors.saveAndFlush(row);
	}

	private TrainingModule trainingModule(Program program, int version) {
		TrainingModule module = new TrainingModule();
		module.setId(UUID.randomUUID());
		module.setProgramId(program.getId());
		module.setCurrentVersion(version);
		module.setVideoId("vid" + version);
		module.setPublishedAt(Instant.now());
		module.setUpdatedAt(Instant.now());
		return trainingModules.saveAndFlush(module);
	}

	private void question(TrainingModule module, int version, int position) {
		TrainingQuestion question = new TrainingQuestion();
		question.setId(UUID.randomUUID());
		question.setModuleId(module.getId());
		question.setVersion(version);
		question.setPosition(position);
		question.setText("Soru " + position);
		question.setOption1("A");
		question.setOption2("B");
		question.setOption3("C");
		question.setOption4("D");
		question.setCorrectOption((short) 1);
		trainingQuestions.saveAndFlush(question);
	}

	private void reviewed(AppUser student, Program program) {
		PrismTrainingReview review = new PrismTrainingReview();
		review.setId(UUID.randomUUID());
		review.setProgramId(program.getId());
		review.setUserId(student.getId());
		review.setCompletedAt(Instant.now());
		review.setDecision(PrismDecision.APPROVED);
		review.setDecidedAt(Instant.now());
		review.setDecidedBy(coordinator.getId());
		prismReviews.saveAndFlush(review);
	}
}
