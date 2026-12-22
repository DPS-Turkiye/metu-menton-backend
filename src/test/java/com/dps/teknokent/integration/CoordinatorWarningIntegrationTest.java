package com.dps.teknokent.integration;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.IskurChannelKind;
import com.dps.teknokent.domain.IskurTeamRole;
import com.dps.teknokent.domain.IskurWorkEntryKind;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurChannel;
import com.dps.teknokent.entity.IskurMessage;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurTeam;
import com.dps.teknokent.entity.IskurUnit;
import com.dps.teknokent.entity.IskurWorkEntry;
import com.dps.teknokent.entity.IskurWorkWeek;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramCoordinatorFeature;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurChannelRepository;
import com.dps.teknokent.repository.IskurMessageRepository;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
import com.dps.teknokent.repository.IskurUnitRepository;
import com.dps.teknokent.repository.IskurWorkEntryRepository;
import com.dps.teknokent.repository.IskurWorkWeekRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.service.PeerReportCalendar;

import jakarta.persistence.EntityManager;

/**
 * The coordinator home's warnings through the ODTÜ edition's security chain and H2. Accounts are stamped with the real
 * clock when saved, so "now" is a month later: everyone signed up thirty days ago and did only what each test adds.
 * Two interns and a leader work in Medya, the unit the coordinator runs; Kerem works in a unit another coordinator
 * runs; Zeynep is a student with no placement.
 */
@SpringBootTest(properties = "app.edition=ODTU")
@AutoConfigureMockMvc
@Transactional
class CoordinatorWarningIntegrationTest {

	private static final String WARNINGS = "/api/coordinator/warnings";
	private final Instant now = Instant.now().plus(Duration.ofDays(30)).truncatedTo(ChronoUnit.SECONDS);

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private ProgramRepository programRepository;
	@Autowired
	private ProgramCoordinatorRepository programCoordinatorRepository;
	@Autowired
	private IskurUnitRepository unitRepository;
	@Autowired
	private IskurTeamRepository teamRepository;
	@Autowired
	private IskurPlacementRepository placementRepository;
	@Autowired
	private IskurWorkWeekRepository weekRepository;
	@Autowired
	private IskurWorkEntryRepository entryRepository;
	@Autowired
	private IskurChannelRepository channelRepository;
	@Autowired
	private IskurMessageRepository messageRepository;
	@Autowired
	private MentorshipRequestRepository requestRepository;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private EntityManager entityManager;
	@MockitoSpyBean
	private PeerReportCalendar calendar;

	private AppUser coordinator;
	private AppUser otherCoordinator;
	private AppUser admin;
	private Program program;
	private AppUser leader;
	private AppUser ayse;
	private AppUser mert;
	private AppUser zeynep;
	private AppUser kerem;
	private MentorshipRequest zeynepsMatch;
	private Meeting zeynepsLatestMiss;
	private IskurTeam media;
	private IskurChannel teamChannel;
	private IskurChannel direct;
	private LocalDate lastWeek;

	@BeforeEach
	void setUp() {
		doReturn(now).when(calendar).now();
		lastWeek = calendar.weekStartOf(calendar.today()).minusDays(7);
		admin = user("Admin Test", UserRole.ADMIN, null);
		coordinator = user("Selin Er", UserRole.COORDINATOR, null);
		otherCoordinator = user("Burak Tan", UserRole.COORDINATOR, null);
		program = program("İŞKUR Güz 2026");
		coordinatorOf(program, coordinator);
		coordinatorOf(program, otherCoordinator);
		Program elsewhere = program("Başka Program");
		coordinatorOf(elsewhere, otherCoordinator);

		media = teamRepository.saveAndFlush(new IskurTeam(unit("Kreatif", coordinator), "Medya", 0, now));
		IskurTeam research = teamRepository
				.saveAndFlush(new IskurTeam(unit("Araştırma", otherCoordinator), "Araştırma", 0, now));
		leader = user("Kaan Yurt", UserRole.MENTEE, program.getId());
		ayse = user("Ayşe Yıldız", UserRole.MENTEE, program.getId());
		mert = user("Mert Demir", UserRole.MENTEE, program.getId());
		zeynep = user("Zeynep Kaya", UserRole.MENTEE, program.getId());
		kerem = user("Kerem Ak", UserRole.MENTEE, program.getId());
		user("Ece Yılmaz", UserRole.MENTEE, elsewhere.getId());
		place(leader, media, IskurTeamRole.LEADER, null);
		place(ayse, media, IskurTeamRole.MEMBER, leader);
		place(mert, media, IskurTeamRole.MEMBER, leader);
		place(kerem, research, IskurTeamRole.MEMBER, null);

		// The team channel: Ayşe asked four days ago and again two days ago, and nobody answered. Mert's 1:1 with the
		// leader was answered. These messages are also the three's latest activity.
		teamChannel = channel(IskurChannelKind.TEAM, media);
		message(teamChannel, ayse, 4);
		message(teamChannel, ayse, 2);
		direct = channel(IskurChannelKind.LEADER_DIRECT, null);
		direct.setLeaderId(leader.getId());
		direct.setMemberId(mert.getId());
		channelRepository.saveAndFlush(direct);
		message(direct, mert, 5);
		message(direct, leader, 4);

		// Last week, two work days: a team target of 11 hours (660 minutes). Ayşe logged 5, Mert 10, the leader none.
		logged(ayse, 300);
		logged(mert, 600);

		// Zeynep missed two sessions in the last two weeks with Mert; one older miss no longer counts.
		zeynepsMatch = match(zeynep, mert);
		zeynepsLatestMiss = noShow(3);
		noShow(10);
		noShow(20);
	}

	@Test
	void theCoordinatorSeesEachWarningOfTheUnitsTheyRun() throws Exception {
		warnings(coordinator)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[?(@.kind == 'INACTIVE_STUDENT')].person.fullName")
						.value(Matchers.contains("Zeynep Kaya")))
				.andExpect(jsonPath("$[?(@.kind == 'INACTIVE_STUDENT')].threshold").value(Matchers.contains(14)))
				.andExpect(jsonPath("$[?(@.kind == 'INACTIVE_STUDENT')].days")
						.value(Matchers.contains(Matchers.greaterThanOrEqualTo(29))))
				.andExpect(
						jsonPath("$[?(@.kind == 'NO_SHOW')].person.fullName").value(Matchers.contains("Zeynep Kaya")))
				.andExpect(jsonPath("$[?(@.kind == 'NO_SHOW')].count").value(Matchers.contains(2)))
				.andExpect(jsonPath("$[?(@.kind == 'NO_SHOW')].days").value(Matchers.contains(3)))
				.andExpect(jsonPath("$[?(@.kind == 'NO_SHOW')].relatedName").value(Matchers.contains("Mert Demir")))
				.andExpect(jsonPath("$[?(@.kind == 'ISKUR_HOURS_BEHIND')].person.fullName")
						.value(Matchers.contains("Kaan Yurt", "Ayşe Yıldız")))
				.andExpect(
						jsonPath("$[?(@.kind == 'ISKUR_HOURS_BEHIND')].loggedMinutes").value(Matchers.contains(0, 300)))
				.andExpect(jsonPath("$[?(@.kind == 'ISKUR_HOURS_BEHIND')].targetMinutes")
						.value(Matchers.contains(660, 660)))
				.andExpect(jsonPath("$[?(@.kind == 'ISKUR_HOURS_BEHIND')].weekStart")
						.value(Matchers.contains(lastWeek.toString(), lastWeek.toString())))
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')].person.fullName")
						.value(Matchers.contains("Kaan Yurt")))
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')].count").value(Matchers.contains(2)))
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')].days").value(Matchers.contains(4)))
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')].relatedName")
						.value(Matchers.contains("Ayşe Yıldız")))
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')].teamName").value(Matchers.contains("Medya")))
				// Kerem works in a unit another coordinator runs.
				.andExpect(jsonPath("$[*].person.fullName").value(Matchers.not(Matchers.hasItem("Kerem Ak"))));
	}

	@Test
	void anotherUnitsCoordinatorAndAnAdminSeeWhatTheyOversee() throws Exception {
		warnings(otherCoordinator)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[?(@.kind == 'INACTIVE_STUDENT')].person.fullName")
						.value(Matchers.containsInAnyOrder("Zeynep Kaya", "Kerem Ak", "Ece Yılmaz")))
				.andExpect(jsonPath("$[?(@.kind == 'ISKUR_HOURS_BEHIND')].person.fullName")
						.value(Matchers.contains("Kerem Ak")))
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')]").isEmpty());
		warnings(admin)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[?(@.kind == 'ISKUR_HOURS_BEHIND')].person.fullName")
						.value(Matchers.containsInAnyOrder("Kaan Yurt", "Ayşe Yıldız", "Kerem Ak")));
	}

	@Test
	void aStudentOutsideTheCallersProgramsIsNeverShown() throws Exception {
		AppUser stranger = user("Deniz Arslan", UserRole.COORDINATOR, null);
		coordinatorOf(program("Kendi Programı"), stranger);

		warnings(stranger).andExpect(status().isOk())
				.andExpect(jsonPath("$[*].person.fullName").value(Matchers.not(Matchers.hasItem("Zeynep Kaya"))));
		mockMvc.perform(get(WARNINGS).param("programId", program.getId().toString()).with(signedInAs(stranger)))
				.andExpect(status().isBadRequest());
	}

	@Test
	void aHandledWarningStaysHiddenUntilItGetsWorse() throws Exception {
		handle(coordinator, "NO_SHOW", zeynep.getId() + "/" + zeynepsLatestMiss.getId())
				.andExpect(status().isNoContent());
		handle(coordinator, "INACTIVE_STUDENT", zeynep.getId().toString()).andExpect(status().isNoContent());

		// Hidden for every coordinator of the program, not only the one who handled it.
		warnings(otherCoordinator)
				.andExpect(jsonPath("$[?(@.kind == 'NO_SHOW')]").isEmpty())
				.andExpect(jsonPath("$[?(@.kind == 'INACTIVE_STUDENT')].person.fullName")
						.value(Matchers.containsInAnyOrder("Kerem Ak", "Ece Yılmaz")));

		noShow(1);
		warnings(coordinator)
				.andExpect(jsonPath("$[?(@.kind == 'NO_SHOW')].count").value(Matchers.contains(3)))
				.andExpect(jsonPath("$[?(@.kind == 'INACTIVE_STUDENT')]").isEmpty());

		// Eight days on, the quiet student is back too.
		doReturn(now.plus(Duration.ofDays(8))).when(calendar).now();
		warnings(coordinator)
				.andExpect(jsonPath("$[?(@.kind == 'INACTIVE_STUDENT')].person.fullName")
						.value(Matchers.contains("Zeynep Kaya")));
	}

	@Test
	void onlyAShownWarningCanBeHandledAndAnAdminOnlyViews() throws Exception {
		handle(coordinator, "INACTIVE_STUDENT", ayse.getId().toString()).andExpect(status().isNotFound());
		handle(coordinator, "ISKUR_HOURS_BEHIND", kerem.getId() + "/" + lastWeek).andExpect(status().isNotFound());
		handle(admin, "NO_SHOW", zeynep.getId() + "/" + zeynepsLatestMiss.getId()).andExpect(status().isBadRequest());
		mockMvc.perform(post(WARNINGS + "/handled").contentType(MediaType.APPLICATION_JSON)
				.content("{\"programId\":\"%s\",\"kind\":\"NO_SHOW\",\"subjectKey\":\"\"}".formatted(program.getId()))
				.with(signedInAs(coordinator))).andExpect(status().isBadRequest());
	}

	@Test
	void aNewWaitAfterAReplyIsANewWarningEvenWhenTheOldOneWasHandled() throws Exception {
		IskurMessage firstAsk = messageRepository.findAll().stream()
				.filter(message -> message.getChannelId().equals(teamChannel.getId()))
				.min(Comparator.comparing(IskurMessage::getCreatedAt)).orElseThrow();
		handle(coordinator, "UNANSWERED_MESSAGE", teamChannel.getId() + "/" + leader.getId() + "/" + firstAsk.getId())
				.andExpect(status().isNoContent());
		warnings(coordinator).andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')]").isEmpty());

		// The leader answers, Ayşe asks once more, and four days pass with no reply: one message, a new wait.
		message(teamChannel, leader, 1);
		message(teamChannel, ayse, 0);
		doReturn(now.plus(Duration.ofDays(4))).when(calendar).now();
		warnings(coordinator)
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')].count").value(Matchers.contains(1)))
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')].days").value(Matchers.contains(4)));
	}

	@Test
	void aWaitAtTheLongestLimitStillCountsAndAFormerLeaderOwesNothing() throws Exception {
		Program saved = programRepository.findById(program.getId()).orElseThrow();
		saved.setUnansweredMessageDays(30);
		programRepository.saveAndFlush(saved);
		message(direct, mert, 31);
		message(direct, mert, 31);
		messageRepository.findAll().stream()
				.filter(message -> message.getChannelId().equals(direct.getId())
						&& !message.getCreatedAt().isBefore(now.minus(Duration.ofDays(5))))
				.forEach(messageRepository::delete);
		direct.setLastMessageAt(now.minus(Duration.ofDays(31)));
		channelRepository.saveAndFlush(direct);

		warnings(coordinator)
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')].relatedName")
						.value(Matchers.contains("Mert Demir")))
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')].days").value(Matchers.contains(31)));

		// Mert now answers to Ayşe as his leader; the old 1:1 is no longer Kaan's to answer.
		IskurPlacement mertsPlace = placementRepository.findByProgramIdAndUserId(program.getId(), mert.getId())
				.orElseThrow();
		mertsPlace.setLeaderId(ayse.getId());
		placementRepository.saveAndFlush(mertsPlace);
		warnings(coordinator)
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')].relatedName")
						.value(Matchers.not(Matchers.hasItem("Mert Demir"))));
	}

	@Test
	void aProgramWarnsOnlyBetweenItsDatesAndOnlyAboutTimeInsideIt() throws Exception {
		LocalDate today = calendar.today();
		dates(today.plusDays(1), null);
		warnings(coordinator).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
		dates(null, today.minusDays(1));
		warnings(coordinator).andExpect(jsonPath("$").isEmpty());

		// Started in the middle of last week: nobody owed that week, and nobody has been quiet for 14 days yet.
		dates(lastWeek.plusDays(1), today);
		warnings(coordinator)
				.andExpect(jsonPath("$[?(@.kind == 'ISKUR_HOURS_BEHIND')]").isEmpty())
				.andExpect(jsonPath("$[?(@.kind == 'INACTIVE_STUDENT')]").isEmpty())
				.andExpect(jsonPath("$[?(@.kind == 'NO_SHOW')]").isNotEmpty());

		dates(lastWeek, today);
		warnings(coordinator).andExpect(jsonPath("$[?(@.kind == 'ISKUR_HOURS_BEHIND')]").isNotEmpty());
	}

	@Test
	void aStudentWhoOnlyReadsOrWasJustApprovedIsNotInactive() throws Exception {
		userRepository.recordSeenAt(zeynep.getId(), now.minus(Duration.ofDays(2)));
		entityManager.clear();
		warnings(coordinator).andExpect(jsonPath("$[?(@.kind == 'INACTIVE_STUDENT')]").isEmpty());

		userRepository.recordSeenAt(zeynep.getId(), now.minus(Duration.ofDays(14)));
		entityManager.clear();
		warnings(coordinator)
				.andExpect(jsonPath("$[?(@.kind == 'INACTIVE_STUDENT')].days").value(Matchers.contains(14)));

		AppUser saved = userRepository.findById(zeynep.getId()).orElseThrow();
		saved.setApprovedAt(now.minus(Duration.ofDays(1)));
		userRepository.saveAndFlush(saved);
		warnings(coordinator).andExpect(jsonPath("$[?(@.kind == 'INACTIVE_STUDENT')]").isEmpty());
	}

	@Test
	void anAccountThatIsNotApprovedAnyMoreGetsNoWarning() throws Exception {
		for (AppUser gone : List.of(leader, ayse, zeynep)) {
			gone.setStatus(gone.getId().equals(ayse.getId()) ? UserAccountStatus.DELETED : UserAccountStatus.REJECTED);
			userRepository.saveAndFlush(gone);
		}
		warnings(coordinator).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
	}

	@Test
	void onlyALeadersOrCoordinatorsMessageEndsTheWaitAndEveryLeaderOwesTheReply() throws Exception {
		AppUser second = user("Deniz Uçar", UserRole.MENTEE, program.getId());
		place(second, media, IskurTeamRole.LEADER, null);
		// Kerem has been moved to another team since he wrote here: not a reply.
		message(teamChannel, kerem, 1);
		warnings(coordinator)
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')].person.fullName")
						.value(Matchers.containsInAnyOrder("Kaan Yurt", "Deniz Uçar")))
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')].days").value(Matchers.contains(4, 4)));

		message(teamChannel, coordinator, 0);
		warnings(coordinator).andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')]").isEmpty());
	}

	@Test
	void aSemesterCoordinatorSeesOnlyTheirFeaturesWarningsAndThreads() throws Exception {
		program.setProgramType(ProgramType.SEMESTER);
		program.setFeatures(EnumSet.of(ProgramFeature.PEER_MENTORING, ProgramFeature.ISKUR));
		programRepository.saveAndFlush(program);
		entityManager.persist(
				new ProgramCoordinatorFeature(program.getId(), coordinator.getId(), ProgramFeature.ISKUR));
		entityManager.persist(new ProgramCoordinatorFeature(program.getId(), otherCoordinator.getId(),
				ProgramFeature.PEER_MENTORING));
		entityManager.flush();

		warnings(coordinator)
				.andExpect(jsonPath("$[?(@.kind == 'NO_SHOW')]").isEmpty())
				.andExpect(jsonPath("$[?(@.kind == 'ISKUR_HOURS_BEHIND')]").isNotEmpty());
		mockMvc.perform(get(WARNINGS).param("programId", program.getId().toString())
				.with(signedInAs(otherCoordinator)))
				.andExpect(jsonPath("$[?(@.kind == 'NO_SHOW')]").isNotEmpty())
				.andExpect(jsonPath("$[?(@.kind == 'ISKUR_HOURS_BEHIND')]").isEmpty())
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')]").isEmpty());

		// Kerem's thread is opened by the peer side; the İŞKUR coordinator of another unit neither opens nor lists it.
		startWith(otherCoordinator, kerem).andExpect(status().isOk());
		startWith(coordinator, kerem).andExpect(status().isBadRequest());
		startWith(coordinator, ayse).andExpect(status().isOk());
		mockMvc.perform(get("/api/coordinator-conversations").with(signedInAs(coordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[*].counterpartName").value(Matchers.contains("Ayşe Yıldız")));
		mockMvc.perform(get("/api/coordinator-conversations").with(signedInAs(otherCoordinator)))
				.andExpect(jsonPath("$[*].counterpartName")
						.value(Matchers.containsInAnyOrder("Ayşe Yıldız", "Kerem Ak")));
	}

	@Test
	void aStudentAndAMentorAreRefusedOnBothEndpoints() throws Exception {
		for (AppUser outsider : List.of(ayse, user("Mentor Test", UserRole.MENTOR, null))) {
			warnings(outsider).andExpect(status().is4xxClientError());
			handle(outsider, "INACTIVE_STUDENT", zeynep.getId().toString()).andExpect(status().is4xxClientError());
		}
	}

	@Test
	void theProgramsSettingsMoveTheThresholds() throws Exception {
		mockMvc.perform(put("/api/coordinator/programs/{id}", program.getId())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"name":"İŞKUR Güz 2026","inactiveAfterDays":60,"iskurHoursMinPercent":40,
						"unansweredMessageDays":5}""")
				.with(signedInAs(coordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.rules.inactiveAfterDays").value(60))
				.andExpect(jsonPath("$.rules.iskurHoursMinPercent").value(40))
				.andExpect(jsonPath("$.rules.unansweredMessageDays").value(5));

		warnings(coordinator)
				.andExpect(jsonPath("$[?(@.kind == 'INACTIVE_STUDENT')]").isEmpty())
				.andExpect(jsonPath("$[?(@.kind == 'ISKUR_HOURS_BEHIND')].person.fullName")
						.value(Matchers.contains("Kaan Yurt")))
				.andExpect(jsonPath("$[?(@.kind == 'ISKUR_HOURS_BEHIND')].threshold").value(Matchers.contains(40)))
				.andExpect(jsonPath("$[?(@.kind == 'UNANSWERED_MESSAGE')]").isEmpty());

		mockMvc.perform(put("/api/coordinator/programs/{id}", program.getId())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"İŞKUR Güz 2026\",\"iskurHoursMinPercent\":101}")
				.with(signedInAs(coordinator)))
				.andExpect(status().isBadRequest());
	}

	@Test
	void theCoordinatorWritesToAStudentThroughTheirPersonalTeam() throws Exception {
		mockMvc.perform(post("/api/coordinator-conversations").contentType(MediaType.APPLICATION_JSON)
				.content("{\"programId\":\"%s\",\"studentId\":\"%s\"}".formatted(program.getId(), ayse.getId()))
				.with(signedInAs(coordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.counterpartType").value("TEAM"))
				.andExpect(jsonPath("$.counterpartName").value("Ayşe Yıldız"));
		Organization team = userRepository.findById(ayse.getId()).orElseThrow().getOrganization();
		assertThat(team).isNotNull();
		assertThat(team.isPersonal()).isTrue();

		// A student of another program is not this program's to write to.
		AppUser ece = userRepository.findAll().stream().filter(user -> "Ece Yılmaz".equals(user.getFullName()))
				.findFirst().orElseThrow();
		mockMvc.perform(post("/api/coordinator-conversations").contentType(MediaType.APPLICATION_JSON)
				.content("{\"programId\":\"%s\",\"studentId\":\"%s\"}".formatted(program.getId(), ece.getId()))
				.with(signedInAs(coordinator)))
				.andExpect(status().isBadRequest());
	}

	private void dates(LocalDate start, LocalDate end) {
		program.setStartDate(start);
		program.setEndDate(end);
		programRepository.saveAndFlush(program);
	}

	private ResultActions startWith(AppUser actor, AppUser student) throws Exception {
		return mockMvc.perform(post("/api/coordinator-conversations").contentType(MediaType.APPLICATION_JSON)
				.content("{\"programId\":\"%s\",\"studentId\":\"%s\"}".formatted(program.getId(), student.getId()))
				.with(signedInAs(actor)));
	}

	private ResultActions warnings(AppUser actor) throws Exception {
		return mockMvc.perform(get(WARNINGS).with(signedInAs(actor)));
	}

	private ResultActions handle(AppUser actor, String kind, String subjectKey) throws Exception {
		return mockMvc.perform(post(WARNINGS + "/handled").contentType(MediaType.APPLICATION_JSON)
				.content("{\"programId\":\"%s\",\"kind\":\"%s\",\"subjectKey\":\"%s\"}".formatted(program.getId(),
						kind, subjectKey))
				.with(signedInAs(actor)));
	}

	private IskurUnit unit(String name, AppUser runBy) {
		IskurUnit unit = new IskurUnit(program.getId(), name, 0, runBy.getId(), now);
		unit.setCoordinatorId(runBy.getId());
		return unitRepository.saveAndFlush(unit);
	}

	private void place(AppUser who, IskurTeam team, IskurTeamRole role, AppUser leadBy) {
		IskurPlacement placement = new IskurPlacement(program.getId(), who.getId(), coordinator.getId(),
				now.minus(Duration.ofDays(21)));
		placement.setTeamId(team.getId());
		placement.setTeamRole(role);
		placement.setLeaderId(leadBy == null ? null : leadBy.getId());
		placement.setWeeklyDays((short) 2);
		placementRepository.saveAndFlush(placement);
	}

	private IskurChannel channel(IskurChannelKind kind, IskurTeam team) {
		IskurChannel channel = new IskurChannel(program.getId(), kind, now.minus(Duration.ofDays(20)));
		channel.setTeamId(team == null ? null : team.getId());
		return channelRepository.saveAndFlush(channel);
	}

	private void message(IskurChannel channel, AppUser from, int daysAgo) {
		Instant at = now.minus(Duration.ofDays(daysAgo));
		messageRepository.saveAndFlush(new IskurMessage(channel.getId(), from.getId(), null, "Soru", false, at));
		channel.setLastMessageAt(at);
		channelRepository.saveAndFlush(channel);
	}

	private void logged(AppUser intern, int minutes) {
		Instant at = now.minus(Duration.ofDays(6));
		IskurWorkWeek week = weekRepository
				.saveAndFlush(new IskurWorkWeek(program.getId(), intern.getId(), lastWeek, at));
		IskurWorkEntry line = new IskurWorkEntry(week.getId(), IskurWorkEntryKind.TEAM, 0, at);
		line.setEntryDate(lastWeek);
		line.setTitle("Afiş tasarımı");
		line.setMinutes(minutes);
		entryRepository.saveAndFlush(line);
		// Support work is not team work.
		IskurWorkEntry support = new IskurWorkEntry(week.getId(), IskurWorkEntryKind.SUPPORT_ACTIVITY, 1, at);
		support.setEntryDate(lastWeek);
		support.setTitle("Atölye");
		support.setMinutes(300);
		entryRepository.saveAndFlush(support);
	}

	private MentorshipRequest match(AppUser mentee, AppUser peerMentor) {
		Organization team = new Organization();
		team.setName(mentee.getFullName());
		team.setPersonal(true);
		team = organizationRepository.saveAndFlush(team);
		mentee.setOrganization(team);
		userRepository.saveAndFlush(mentee);
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(mentee);
		request.setMentor(peerMentor);
		request.setOrganization(team);
		request.setProgram(program);
		request.setRequestedForName(mentee.getFullName());
		request.setSupportArea("CAREER_INTERNSHIP");
		request.setSummary("Staj başvurusu");
		request.setUrgency(MentorshipRequestUrgency.NOT_URGENT);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.IN_PERSON);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		return requestRepository.saveAndFlush(request);
	}

	private Meeting noShow(int daysAgo) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(zeynepsMatch.getOrganization());
		meeting.setMentor(zeynepsMatch.getMentor());
		meeting.setMentorshipRequest(zeynepsMatch);
		meeting.setScheduledAt(now.minus(Duration.ofDays(daysAgo)));
		meeting.setDurationMinutes(45);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		meeting.setNoShowAt(now.minus(Duration.ofDays(daysAgo)).plus(Duration.ofHours(1)));
		return meetingRepository.saveAndFlush(meeting);
	}

	private AppUser user(String name, UserRole role, UUID programId) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@warnings.test");
		user.setRole(role);
		user.setProgramId(programId);
		return userRepository.saveAndFlush(user);
	}

	private Program program(String name) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName(name);
		created.setCreatedBy(admin.getId());
		created.setCreatedAt(now);
		created.setStatus(ProgramStatus.ACTIVE);
		created.setProgramType(ProgramType.PEER_MENTORING);
		return programRepository.saveAndFlush(created);
	}

	private void coordinatorOf(Program coordinated, AppUser user) {
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(coordinated.getId());
		link.setUserId(user.getId());
		link.setAddedBy(admin.getId());
		link.setCreatedAt(now);
		programCoordinatorRepository.saveAndFlush(link);
	}
}
