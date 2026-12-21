package com.dps.teknokent.integration;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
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

import com.dps.teknokent.domain.IskurTeamRole;
import com.dps.teknokent.domain.IskurWeekDecision;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurTeam;
import com.dps.teknokent.entity.IskurUnit;
import com.dps.teknokent.entity.IskurWorkWeek;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
import com.dps.teknokent.repository.IskurUnitRepository;
import com.dps.teknokent.repository.IskurWorkWeekRepository;
import com.dps.teknokent.repository.NotificationRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.service.IskurWeekReminderService;
import com.dps.teknokent.service.MailService;
import com.dps.teknokent.service.PeerReportCalendar;

/**
 * How the coordinators follow the weekly logs, and the reminders, through the ODTÜ edition's security chain and H2.
 * "Now" is Thursday 26 November 2026: this week starts on the 23rd, last week on the 16th.
 */
@SpringBootTest(properties = "app.edition=ODTU")
@AutoConfigureMockMvc
@Transactional
class IskurWeekTrackingIntegrationTest {

	private static final Instant NOW = Instant.parse("2026-11-26T12:00:00Z");
	private static final LocalDate THIS_WEEK = LocalDate.of(2026, 11, 23);
	private static final LocalDate LAST_WEEK = LocalDate.of(2026, 11, 16);
	private static final LocalDate OLDER_WEEK = LocalDate.of(2026, 11, 9);
	private static final String SUMMARY = "/api/coordinator/iskur/weeks/summary";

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
	private NotificationRepository notificationRepository;
	@Autowired
	private IskurWeekReminderService reminders;
	@MockitoSpyBean
	private PeerReportCalendar calendar;
	@MockitoSpyBean
	private MailService mailService;

	private AppUser coordinator;
	private Program program;
	private AppUser zeynep;
	private AppUser kaan;
	private AppUser mert;
	private AppUser ayse;
	private AppUser deniz;
	private AppUser can;
	private IskurWorkWeek aysesLastWeek;
	private IskurWorkWeek aysesOlderWeek;
	private IskurWorkWeek zeynepsLastWeek;

	@BeforeEach
	void setUp() {
		doReturn(NOW).when(calendar).now();
		doReturn(true).when(mailService).reaches(anyString());
		doNothing().when(mailService).sendOptionalAfterCommit(any(AppUser.class), any(NotificationCategory.class),
				anyString(), anyString());
		coordinator = user("Selin Er", UserRole.COORDINATOR);
		program = program();
		coordinatorOf(program, coordinator);
		IskurUnit unit = new IskurUnit(program.getId(), "Kreatif ve Dijital Üretim", 0, coordinator.getId(), NOW);
		unit.setCoordinatorId(coordinator.getId());
		unitRepository.saveAndFlush(unit);
		IskurTeam media = teamRepository.saveAndFlush(new IskurTeam(unit, "Medya ve Kreatif Üretim", 0, NOW));
		IskurTeam digital = teamRepository.saveAndFlush(new IskurTeam(unit, "Dijital Dönüşüm", 1, NOW));

		zeynep = user("Zeynep Kaya", UserRole.MENTEE);
		kaan = user("Kaan Yurt", UserRole.MENTEE);
		mert = user("Mert Demir", UserRole.MENTEE);
		ayse = user("Ayşe Yıldız", UserRole.MENTEE);
		deniz = user("Deniz Arslan", UserRole.MENTEE);
		can = user("Can Yeni", UserRole.MENTEE);
		Instant placed = Instant.parse("2026-11-03T09:00:00Z");
		place(zeynep, media, IskurTeamRole.LEADER, null, placed);
		place(kaan, media, IskurTeamRole.LEADER, null, placed);
		place(mert, media, IskurTeamRole.MEMBER, zeynep, placed);
		place(ayse, media, IskurTeamRole.MEMBER, kaan, placed);
		place(deniz, digital, IskurTeamRole.MEMBER, null, placed);
		// Placed on Tuesday this week: last week was not his to send.
		place(can, digital, IskurTeamRole.MEMBER, null, Instant.parse("2026-11-24T09:00:00Z"));

		// Last week: Mert approved by Zeynep, Ayşe waiting six days for Kaan, Zeynep waiting a day for the
		// coordinators, Kaan still a draft, Deniz nothing at all.
		decided(sent(mert, LAST_WEEK, Instant.parse("2026-11-20T10:00:00Z")), IskurWeekDecision.APPROVE, zeynep, null);
		aysesLastWeek = sent(ayse, LAST_WEEK, Instant.parse("2026-11-20T10:00:00Z"));
		zeynepsLastWeek = sent(zeynep, LAST_WEEK, Instant.parse("2026-11-25T10:00:00Z"));
		weekRepository.saveAndFlush(new IskurWorkWeek(program.getId(), kaan.getId(), LAST_WEEK, NOW));
		// This week: Mert sent back, and he objected.
		decided(sent(mert, THIS_WEEK, Instant.parse("2026-11-24T10:00:00Z")), IskurWeekDecision.REVISION, zeynep,
				"Bağlantıyı notta paylaştım");
		// Two weeks ago, Ayşe's week still waits.
		aysesOlderWeek = sent(ayse, OLDER_WEEK, Instant.parse("2026-11-13T10:00:00Z"));
	}

	@Test
	void theTableShowsEveryInternsTwoWeeksAndOnWhomASentWeekWaits() throws Exception {
		tracking(coordinator)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.thisWeek").value("2026-11-23"))
				.andExpect(jsonPath("$.lastWeek").value("2026-11-16"))
				.andExpect(jsonPath("$.waitDays").value(3))
				.andExpect(jsonPath("$.teams[*].name")
						.value(Matchers.contains("Medya ve Kreatif Üretim", "Dijital Dönüşüm")))
				.andExpect(jsonPath("$.leaders[*].fullName").value(Matchers.contains("Kaan Yurt", "Zeynep Kaya")))
				// Team order, then names in Turkish order.
				.andExpect(jsonPath("$.rows[*].fullName").value(Matchers.contains("Ayşe Yıldız", "Kaan Yurt",
						"Mert Demir", "Zeynep Kaya", "Can Yeni", "Deniz Arslan")))
				// Ayşe: waiting six days on her team's leaders, Kaan and Zeynep alike.
				.andExpect(jsonPath("$.rows[0].reviewerKind").value("LEADER"))
				.andExpect(jsonPath("$.rows[0].reviewers[*].fullName")
						.value(Matchers.contains("Kaan Yurt", "Zeynep Kaya")))
				.andExpect(jsonPath("$.rows[0].lastWeek.state").value("WAITING"))
				.andExpect(jsonPath("$.rows[0].lastWeek.waitingDays").value(6))
				.andExpect(jsonPath("$.rows[0].lastWeek.weekId").value(aysesLastWeek.getId().toString()))
				.andExpect(jsonPath("$.rows[0].thisWeek.state").value("NOT_SENT"))
				// Kaan: a leader, reviewed by the coordinators; a draft counts as not sent and is not opened.
				.andExpect(jsonPath("$.rows[1].role").value("LEADER"))
				.andExpect(jsonPath("$.rows[1].reviewerKind").value("COORDINATOR"))
				.andExpect(jsonPath("$.rows[1].reviewers").isEmpty())
				.andExpect(jsonPath("$.rows[1].lastWeek.state").value("NOT_SENT"))
				.andExpect(jsonPath("$.rows[1].lastWeek.weekId").doesNotExist())
				// Mert: approved by Zeynep last week, sent back this week with an objection.
				.andExpect(jsonPath("$.rows[2].lastWeek.state").value("APPROVED"))
				.andExpect(jsonPath("$.rows[2].lastWeek.decidedBy.fullName").value("Zeynep Kaya"))
				.andExpect(jsonPath("$.rows[2].lastWeek.waitingDays").value(0))
				.andExpect(jsonPath("$.rows[2].thisWeek.state").value("REVISION_REQUESTED"))
				.andExpect(jsonPath("$.rows[2].thisWeek.objected").value(true))
				// Zeynep: waiting one day on the coordinators.
				.andExpect(jsonPath("$.rows[3].reviewerKind").value("COORDINATOR"))
				.andExpect(jsonPath("$.rows[3].lastWeek.state").value("WAITING"))
				.andExpect(jsonPath("$.rows[3].lastWeek.waitingDays").value(1))
				// Can joined this week; Deniz's team has no leader, so the coordinators review him.
				.andExpect(jsonPath("$.rows[4].lastWeek.state").value("NOT_EXPECTED"))
				.andExpect(jsonPath("$.rows[4].thisWeek.state").value("NOT_SENT"))
				.andExpect(jsonPath("$.rows[5].reviewerKind").value("COORDINATOR"))
				.andExpect(jsonPath("$.rows[5].lastWeek.state").value("NOT_SENT"))
				// Older weeks still waiting are listed apart.
				.andExpect(jsonPath("$.olderWaiting[*].weekId")
						.value(Matchers.contains(aysesOlderWeek.getId().toString())))
				.andExpect(jsonPath("$.olderWaiting[0].weekStart").value("2026-11-09"))
				.andExpect(jsonPath("$.olderWaiting[0].waitingDays").value(13))
				.andExpect(jsonPath("$.olderWaiting[0].reviewers[*].fullName")
						.value(Matchers.contains("Kaan Yurt", "Zeynep Kaya")));
	}

	@Test
	void onlyTheProgramsCoordinatorsSeeTheTable() throws Exception {
		tracking(mert).andExpect(status().isBadRequest());
		AppUser stranger = user("Başka Koordinatör", UserRole.COORDINATOR);
		tracking(stranger).andExpect(status().isBadRequest());
		mockMvc.perform(get(SUMMARY).param("actorId", stranger.getId().toString()).with(signedInAs(stranger)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$").isEmpty());
		mockMvc.perform(get(SUMMARY).param("actorId", mert.getId().toString()).with(signedInAs(mert)))
				.andExpect(status().isBadRequest());
		// Signed in as Mert while naming the coordinator: the session wins.
		mockMvc.perform(get("/api/coordinator/programs/{id}/iskur/weeks/tracking", program.getId())
				.param("actorId", coordinator.getId().toString())
				.with(signedInAs(mert)))
				.andExpect(status().isBadRequest());
	}

	@Test
	void theHomeBoxCountsLastWeeksUnsentAndTheWeeksWaitingTooLong() throws Exception {
		mockMvc.perform(get(SUMMARY).param("actorId", coordinator.getId().toString()).with(signedInAs(coordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[*].programId").value(Matchers.contains(program.getId().toString())))
				.andExpect(jsonPath("$[0].programName").value("İŞKUR Güz 2026"))
				.andExpect(jsonPath("$[0].lastWeek").value("2026-11-16"))
				// Kaan's draft and Deniz; not Can, placed this week.
				.andExpect(jsonPath("$[0].notSentLastWeek").value(2))
				// Ayşe's two weeks; Zeynep's waited only a day.
				.andExpect(jsonPath("$[0].waitingLong").value(2))
				.andExpect(jsonPath("$[0].waitDays").value(3));
		mockMvc.perform(get(SUMMARY).param("actorId", coordinator.getId().toString())
				.param("programId", program.getId().toString()).with(signedInAs(coordinator)))
				.andExpect(jsonPath("$[0].notSentLastWeek").value(2));

		program.setStatus(ProgramStatus.COMPLETED);
		programRepository.saveAndFlush(program);
		mockMvc.perform(get(SUMMARY).param("actorId", coordinator.getId().toString()).with(signedInAs(coordinator)))
				.andExpect(jsonPath("$").isEmpty());
	}

	@Test
	void aCoordinatorSeesOnlyTheUnitsTheyRunAndAnAdminSeesThemAll() throws Exception {
		AppUser ece = user("Ece Koç", UserRole.COORDINATOR);
		coordinatorOf(program, ece);
		IskurUnit field = new IskurUnit(program.getId(), "Saha Çalışmaları", 1, ece.getId(), NOW);
		field.setCoordinatorId(ece.getId());
		unitRepository.saveAndFlush(field);
		IskurTeam fieldTeam = teamRepository.saveAndFlush(new IskurTeam(field, "Saha Ekibi", 0, NOW));
		AppUser elif = user("Elif Su", UserRole.MENTEE);
		place(elif, fieldTeam, IskurTeamRole.MEMBER, null, Instant.parse("2026-11-03T09:00:00Z"));
		IskurWorkWeek elifsWeek = sent(elif, LAST_WEEK, Instant.parse("2026-11-20T10:00:00Z"));

		// Selin runs the first unit: Elif is not hers to see.
		tracking(coordinator)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.rows[*].fullName").value(Matchers.not(Matchers.hasItem("Elif Su"))))
				.andExpect(jsonPath("$.teams[*].name")
						.value(Matchers.contains("Medya ve Kreatif Üretim", "Dijital Dönüşüm")));
		coordinatorWeek(coordinator, elifsWeek).andExpect(status().isNotFound());
		mockMvc.perform(post("/api/coordinator/programs/{id}/iskur/weeks/{weekId}/decision", program.getId(),
				elifsWeek.getId())
				.with(signedInAs(coordinator))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"decision\":\"APPROVE\",\"timeMatchesWork\":true,\"effortDocumented\":true,"
						+ "\"outputsSufficient\":true,\"reason\":null}"))
				.andExpect(status().isNotFound());
		coordinatorQueue(coordinator)
				.andExpect(jsonPath("$.people[*].fullName").value(Matchers.not(Matchers.hasItem("Elif Su"))));

		// Ece runs the second unit only: she sees and decides Elif's week, and not Zeynep's.
		tracking(ece)
				.andExpect(jsonPath("$.rows[*].fullName").value(Matchers.contains("Elif Su")))
				.andExpect(jsonPath("$.teams[*].name").value(Matchers.contains("Saha Ekibi")))
				.andExpect(jsonPath("$.leaders").isEmpty());
		coordinatorWeek(ece, elifsWeek)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.canDecide").value(true));
		coordinatorWeek(ece, zeynepsLastWeek).andExpect(status().isNotFound());
		coordinatorQueue(ece).andExpect(jsonPath("$.people[*].fullName").value(Matchers.contains("Elif Su")));
		mockMvc.perform(get(SUMMARY).param("actorId", ece.getId().toString()).with(signedInAs(ece)))
				.andExpect(jsonPath("$[0].notSentLastWeek").value(0))
				.andExpect(jsonPath("$[0].waitingLong").value(1));

		// An admin oversees every unit.
		AppUser admin = user("Yönetici Hesap", UserRole.ADMIN);
		tracking(admin)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.rows.length()").value(7));

		// Ece leaves the program: her unit counts as one without a coordinator, so Selin sees it, and the nudge
		// about Elif's week goes to the program's coordinators, not to Ece.
		programCoordinatorRepository.delete(
				programCoordinatorRepository.findByProgramIdAndUserId(program.getId(), ece.getId()).orElseThrow());
		programCoordinatorRepository.flush();
		coordinatorWeek(coordinator, elifsWeek).andExpect(status().isOk());
		tracking(coordinator).andExpect(jsonPath("$.rows[*].fullName").value(Matchers.hasItem("Elif Su")));
		reminders.nudgeReviewers();
		String elifsNudge = "/coordinator/programs/" + program.getId() + "/iskur/weeks/" + elifsWeek.getId()
				+ "?from=reminder";
		assertThat(notificationsOf(coordinator)).extracting(Notification::getHref).contains(elifsNudge);
		assertThat(notificationsOf(ece)).extracting(Notification::getHref).doesNotContain(elifsNudge);

		// A unit without a coordinator at all is every coordinator's to see too.
		field.setCoordinatorId(null);
		unitRepository.saveAndFlush(field);
		coordinatorWeek(coordinator, elifsWeek).andExpect(status().isOk());
	}

	@Test
	void remindsTheInternsWhoHaveNotSentOncePerRun() {
		assertThat(reminders.remindLastWeek()).isEqualTo(2);
		assertThat(notificationsOf(kaan)).singleElement()
				.satisfies(notification -> assertThat(notification.getHref())
						.isEqualTo("/student/work-log?view=weekly&week=2026-11-16"))
				.satisfies(notification -> assertThat(notification.getBody()).contains("16.11.2026"));
		assertThat(notificationsOf(deniz)).hasSize(1);
		assertThat(notificationsOf(can)).isEmpty();
		assertThat(notificationsOf(ayse)).isEmpty();
		verify(mailService).sendOptionalAfterCommit(to(kaan), eq(NotificationCategory.GENERAL),
				eq("Hocam: haftalık kaydını göndermeyi unutma"),
				argThat(body -> body.contains("16.11.2026")
						&& body.contains("/student/work-log?view=weekly&week=2026-11-16")));
		// A second run the same day tells no one again.
		assertThat(reminders.remindLastWeek()).isZero();

		// This week: everyone but Mert, whose week was sent (and sent back to him).
		assertThat(reminders.remindThisWeek()).isEqualTo(5);
		assertThat(notificationsOf(mert)).isEmpty();
	}

	@Test
	void remindsOnlyApprovedAccountsAndNothingOnceTheProgramHasEnded() {
		deniz.setStatus(UserAccountStatus.PENDING);
		userRepository.saveAndFlush(deniz);
		assertThat(reminders.remindLastWeek()).isEqualTo(1);
		assertThat(notificationsOf(deniz)).isEmpty();
		assertThat(notificationsOf(kaan)).hasSize(1);

		// The program ended last Friday: no one is asked about this week.
		program.setEndDate(LocalDate.parse("2026-11-20"));
		programRepository.saveAndFlush(program);
		assertThat(reminders.remindThisWeek()).isZero();
	}

	@Test
	void nudgesEveryReviewerOnceWhenASentWeekHasWaitedTooLong() {
		// Both of the team's leaders review Ayşe's weeks, so both are nudged, each once per week.
		assertThat(reminders.nudgeReviewers()).isEqualTo(4);
		for (AppUser leader : List.of(kaan, zeynep)) {
			assertThat(notificationsOf(leader))
					.extracting(Notification::getHref)
					.containsExactlyInAnyOrder("/student/team/weeks/" + aysesLastWeek.getId() + "?from=reminder",
							"/student/team/weeks/" + aysesOlderWeek.getId() + "?from=reminder");
		}
		assertThat(notificationsOf(kaan))
				.allSatisfy(notification -> assertThat(notification.getBody()).contains("Ayşe Yıldız"));
		// The mail leaves the intern's name out.
		verify(mailService, times(2)).sendOptionalAfterCommit(to(kaan), eq(NotificationCategory.GENERAL),
				eq("Hocam: değerlendirme bekleyen haftalık kayıt"), argThat(body -> !body.contains("Ayşe")));
		// Zeynep's week has waited a day: no one is nudged about it yet, and nothing twice.
		assertThat(notificationsOf(coordinator)).isEmpty();
		assertThat(reminders.nudgeReviewers()).isZero();

		// Three days later her week has waited four: the unit's coordinator is nudged, with the coordinator link.
		doReturn(Instant.parse("2026-11-29T12:00:00Z")).when(calendar).now();
		assertThat(reminders.nudgeReviewers()).isEqualTo(1);
		assertThat(notificationsOf(coordinator)).singleElement()
				.satisfies(notification -> assertThat(notification.getHref()).isEqualTo("/coordinator/programs/"
						+ program.getId() + "/iskur/weeks/" + zeynepsLastWeek.getId() + "?from=reminder"));
		verify(mailService).sendOptionalAfterCommit(to(coordinator), eq(NotificationCategory.GENERAL),
				eq("Hocam: değerlendirme bekleyen haftalık kayıt"), anyString());
	}

	private static AppUser to(AppUser user) {
		return argThat(recipient -> recipient != null && user.getId().equals(recipient.getId()));
	}

	private List<Notification> notificationsOf(AppUser user) {
		return notificationRepository.findByRecipientIdOrderByCreatedAtDesc(user.getId());
	}

	private ResultActions tracking(AppUser actor) throws Exception {
		return mockMvc.perform(get("/api/coordinator/programs/{id}/iskur/weeks/tracking", program.getId())
				.param("actorId", actor.getId().toString())
				.with(signedInAs(actor)));
	}

	private ResultActions coordinatorWeek(AppUser actor, IskurWorkWeek week) throws Exception {
		return mockMvc.perform(get("/api/coordinator/programs/{id}/iskur/weeks/{weekId}", program.getId(),
				week.getId()).with(signedInAs(actor)));
	}

	private ResultActions coordinatorQueue(AppUser actor) throws Exception {
		return mockMvc.perform(get("/api/coordinator/programs/{id}/iskur/weeks", program.getId())
				.param("weekStart", LAST_WEEK.toString())
				.with(signedInAs(actor)));
	}

	private IskurWorkWeek sent(AppUser intern, LocalDate monday, Instant at) {
		IskurWorkWeek week = new IskurWorkWeek(program.getId(), intern.getId(), monday, at);
		week.submit(at);
		return weekRepository.saveAndFlush(week);
	}

	private void decided(IskurWorkWeek week, IskurWeekDecision decision, AppUser by, String objection) {
		week.decide(decision, decision == IskurWeekDecision.APPROVE ? null : "Çıktı eksik", true, true, true,
				by.getId(), NOW);
		if (objection != null) {
			week.setObjection(objection);
			week.setObjectedAt(NOW);
		}
		weekRepository.saveAndFlush(week);
	}

	private void place(AppUser who, IskurTeam into, IskurTeamRole role, AppUser leader, Instant at) {
		IskurPlacement placement = new IskurPlacement(program.getId(), who.getId(), coordinator.getId(), at);
		placement.setTeamId(into.getId());
		placement.setTeamRole(role);
		placement.setLeaderId(leader == null ? null : leader.getId());
		placement.setWeeklyDays((short) 2);
		placementRepository.saveAndFlush(placement);
	}

	private AppUser user(String name, UserRole role) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@example.test");
		user.setRole(role);
		return userRepository.saveAndFlush(user);
	}

	private Program program() {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName("İŞKUR Güz 2026");
		created.setCreatedBy(coordinator.getId());
		created.setCreatedAt(NOW);
		created.setStatus(ProgramStatus.ACTIVE);
		created.setProgramType(ProgramType.PEER_MENTORING);
		return programRepository.saveAndFlush(created);
	}

	private void coordinatorOf(Program coordinated, AppUser user) {
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(coordinated.getId());
		link.setUserId(user.getId());
		link.setAddedBy(user.getId());
		link.setCreatedAt(NOW);
		programCoordinatorRepository.saveAndFlush(link);
	}
}
