package com.dps.teknokent.integration;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.IskurGroupTaskScope;
import com.dps.teknokent.domain.IskurTaskKind;
import com.dps.teknokent.domain.IskurTeamRole;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurGroupTask;
import com.dps.teknokent.entity.IskurInternEmail;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurTeam;
import com.dps.teknokent.entity.IskurUnit;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurGroupTaskRepository;
import com.dps.teknokent.repository.IskurInternEmailRepository;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurTaskRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
import com.dps.teknokent.repository.IskurUnitRepository;
import com.dps.teknokent.repository.NotificationRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.MeetingSlotTimes;

import jakarta.persistence.EntityManager;

/**
 * The coordinator's tasks of the week for a unit or a team, and Ekibim's card for them, through the ODTÜ edition's
 * real security chain and an H2 database.
 */
@SpringBootTest(properties = "app.edition=ODTU")
@AutoConfigureMockMvc
@Transactional
class IskurGroupTaskIntegrationTest {

	private static final String BASE = "/api/coordinator/programs/{programId}/iskur/group-tasks";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private IskurInternEmailRepository internEmailRepository;
	@Autowired
	private ProgramRepository programRepository;
	@Autowired
	private IskurUnitRepository unitRepository;
	@Autowired
	private IskurTeamRepository teamRepository;
	@Autowired
	private IskurPlacementRepository placementRepository;
	@Autowired
	private IskurGroupTaskRepository groupTaskRepository;
	@Autowired
	private IskurTaskRepository taskRepository;
	@Autowired
	private NotificationRepository notificationRepository;
	@Autowired
	private EntityManager entityManager;

	private AppUser coordinator;
	private AppUser otherCoordinator;
	private Program program;
	private IskurUnit unit;
	private IskurTeam media;
	private IskurTeam digital;
	private IskurTeam campus;
	private AppUser zeynep;
	private AppUser mert;
	private AppUser kaan;
	private AppUser ece;
	private AppUser deniz;
	private LocalDate monday;
	private LocalDate today;

	@BeforeEach
	void setUp() {
		coordinator = user("Selin Er", UserRole.COORDINATOR, null);
		otherCoordinator = user("Başka Koordinatör", UserRole.COORDINATOR, null);
		program = program("İŞKUR Güz 2026", coordinator);
		program("Başka Program", otherCoordinator);
		unit = unitRepository.saveAndFlush(new IskurUnit(program.getId(), "Kreatif ve Dijital Üretim", 0,
				coordinator.getId(), Instant.now()));
		IskurUnit otherUnit = unitRepository.saveAndFlush(new IskurUnit(program.getId(), "Kampüs ve Topluluk Yaşamı",
				1, null, Instant.now()));
		media = teamRepository.saveAndFlush(new IskurTeam(unit, "Medya ve Kreatif Üretim", 0, Instant.now()));
		digital = teamRepository.saveAndFlush(new IskurTeam(unit, "Dijital Dönüşüm", 1, Instant.now()));
		campus = teamRepository.saveAndFlush(new IskurTeam(otherUnit, "Kampüs Etkinlikleri", 0, Instant.now()));

		zeynep = user("Zeynep Kaya", UserRole.MENTEE, program);
		mert = user("Mert Demir", UserRole.MENTEE, program);
		kaan = user("Kaan Yurt", UserRole.MENTEE, program);
		ece = user("Ece Tan", UserRole.MENTEE, program);
		deniz = user("Deniz Arslan", UserRole.MENTEE, program);
		place(zeynep, media, IskurTeamRole.LEADER, null);
		place(mert, media, IskurTeamRole.MEMBER, zeynep);
		place(kaan, digital, IskurTeamRole.LEADER, null);
		place(ece, digital, IskurTeamRole.MEMBER, kaan);
		place(deniz, campus, IskurTeamRole.LEADER, null);

		today = LocalDate.now(MeetingSlotTimes.APP_ZONE);
		monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
	}

	@Test
	void aUnitTaskReachesEveryLeaderOfTheUnitButNoMember() throws Exception {
		create(coordinator, IskurGroupTaskScope.UNIT, unit.getId(), monday, "Bilim Sohbetleri afişleri", 120,
				monday.plusDays(4), true)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.weekStart").value(monday.toString()))
				.andExpect(jsonPath("$.editable").value(true))
				.andExpect(jsonPath("$.tasks[0].scope").value("UNIT"))
				.andExpect(jsonPath("$.tasks[0].unitName").value("Kreatif ve Dijital Üretim"))
				.andExpect(jsonPath("$.tasks[0].teamName").doesNotExist())
				.andExpect(jsonPath("$.tasks[0].createdByName").value("Selin Er"))
				.andExpect(jsonPath("$.tasks[0].teams[*].teamName")
						.value(Matchers.contains("Medya ve Kreatif Üretim", "Dijital Dönüşüm")))
				.andExpect(jsonPath("$.tasks[0].teams[*].done").value(Matchers.contains(false, false)));

		assertThat(inbox(zeynep)).singleElement().satisfies(notification -> {
			assertThat(notification.getCategory()).isEqualTo(NotificationCategory.TASK_ASSIGNED);
			assertThat(notification.getBody()).contains("Selin Er", "Bilim Sohbetleri afişleri");
			assertThat(notification.getHref()).isEqualTo("/student/team");
		});
		assertThat(inbox(kaan)).hasSize(1);
		assertThat(inbox(mert)).isEmpty();
		assertThat(inbox(ece)).isEmpty();
		assertThat(inbox(deniz)).isEmpty();

		teamTasks(mert)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.canManage").value(false))
				.andExpect(jsonPath("$.tasks[0].title").value("Bilim Sohbetleri afişleri"))
				.andExpect(jsonPath("$.tasks[0].estimatedMinutes").value(120));
		teamTasks(deniz).andExpect(jsonPath("$.tasks").isEmpty());
	}

	@Test
	void aTeamTaskReachesOnlyThatTeam() throws Exception {
		create(coordinator, IskurGroupTaskScope.TEAM, digital.getId(), monday, "Web sitesi içerik planı", null, null,
				false)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.tasks[0].teamName").value("Dijital Dönüşüm"))
				.andExpect(jsonPath("$.tasks[0].teams[*].teamName").value(Matchers.contains("Dijital Dönüşüm")));

		teamTasks(kaan)
				.andExpect(jsonPath("$.canManage").value(true))
				.andExpect(jsonPath("$.tasks[0].scope").value("TEAM"))
				.andExpect(jsonPath("$.tasks[0].estimatedMinutes").doesNotExist());
		teamTasks(zeynep).andExpect(jsonPath("$.tasks").isEmpty());
		assertThat(inbox(kaan)).hasSize(1);
		assertThat(inbox(zeynep)).isEmpty();
	}

	@Test
	void aLeaderMarksItDoneForTheirOwnTeamAndMembersOnlyRead() throws Exception {
		UUID taskId = createdId(IskurGroupTaskScope.UNIT, unit.getId(), "Afiş için 2 görsel öneri", true);

		done(mert, taskId, "https://example.test/afis.pdf", null).andExpect(status().isForbidden());
		done(zeynep, taskId, null, " ").andExpect(status().isBadRequest());
		done(zeynep, taskId, "ftp://example.test/afis.pdf", null).andExpect(status().isBadRequest());
		done(deniz, taskId, "https://example.test/afis.pdf", null).andExpect(status().isNotFound());
		done(zeynep, taskId, "https://example.test/afis.pdf", "İki öneri hazır")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.tasks[0].done").value(true))
				.andExpect(jsonPath("$.tasks[0].completedByName").value("Zeynep Kaya"))
				.andExpect(jsonPath("$.tasks[0].outputLink").value("https://example.test/afis.pdf"))
				.andExpect(jsonPath("$.tasks[0].outputNote").value("İki öneri hazır"));

		// Done for Zeynep's team only; Kaan's team is still open.
		teamTasks(mert).andExpect(jsonPath("$.tasks[0].done").value(true));
		teamTasks(kaan).andExpect(jsonPath("$.tasks[0].done").value(false));
		list(coordinator, monday)
				.andExpect(jsonPath("$.tasks[0].teams[*].done").value(Matchers.contains(true, false)))
				.andExpect(jsonPath("$.tasks[0].teams[0].outputLink").value("https://example.test/afis.pdf"))
				.andExpect(jsonPath("$.tasks[0].teams[0].completedByName").value("Zeynep Kaya"));

		reopen(mert, taskId).andExpect(status().isForbidden());
		reopen(zeynep, taskId)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.tasks[0].done").value(false))
				.andExpect(jsonPath("$.tasks[0].outputLink").doesNotExist());
	}

	@Test
	void aPersonTaskMadeFromItIsCountedPerTeam() throws Exception {
		UUID taskId = createdId(IskurGroupTaskScope.UNIT, unit.getId(), "Sponsor listesi", false);
		UUID otherUnitTask = createdId(IskurGroupTaskScope.TEAM, campus.getId(), "Kampüs turu", false);

		assignFrom(zeynep, mert, taskId).andExpect(status().isOk());
		assignFrom(zeynep, mert, otherUnitTask).andExpect(status().isBadRequest());

		teamTasks(zeynep).andExpect(jsonPath("$.tasks[0].personTaskCount").value(1));
		teamTasks(kaan).andExpect(jsonPath("$.tasks[0].personTaskCount").value(0));
		list(coordinator, monday)
				.andExpect(jsonPath("$.tasks[0].teams[*].personTaskCount").value(Matchers.contains(1, 0)));
		assertThat(taskRepository.findAll()).singleElement()
				.satisfies(task -> assertThat(task.getGroupTaskId()).isEqualTo(taskId));
	}

	@Test
	void anEditKeepsTheTargetAndWeekAndTellsTheLeaders() throws Exception {
		UUID taskId = createdId(IskurGroupTaskScope.TEAM, media.getId(), "Haftalık plan", false);

		edit(coordinator, taskId, IskurGroupTaskScope.TEAM, media.getId(), monday, "Haftalık plan ve bütçe")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.tasks[0].title").value("Haftalık plan ve bütçe"));
		edit(coordinator, taskId, IskurGroupTaskScope.TEAM, digital.getId(), monday, "Başka ekip")
				.andExpect(status().isBadRequest());
		edit(coordinator, taskId, IskurGroupTaskScope.TEAM, media.getId(), monday.plusWeeks(1), "Başka hafta")
				.andExpect(status().isBadRequest());
		assertThat(titles(zeynep)).contains("Haftalık görev güncellendi");
	}

	@Test
	void deletingItKeepsThePersonTasksAndTellsTheLeaders() throws Exception {
		UUID taskId = createdId(IskurGroupTaskScope.TEAM, media.getId(), "Konuşmacı metinleri", false);
		assignFrom(zeynep, mert, taskId).andExpect(status().isOk());

		mockMvc.perform(delete(BASE + "/{taskId}", program.getId(), taskId)
				.param("actorId", coordinator.getId().toString())
				.with(signedInAs(coordinator)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.tasks").isEmpty());

		// Read back from the table, not from the entities this test's transaction still holds.
		entityManager.flush();
		entityManager.clear();
		assertThat(groupTaskRepository.findAll()).isEmpty();
		assertThat(taskRepository.findAll()).singleElement()
				.satisfies(task -> assertThat(task.getGroupTaskId()).isNull());
		assertThat(titles(zeynep)).contains("Haftalık görev kaldırıldı");
	}

	@Test
	void copiesLastWeeksTasksOnceAndTellsEachLeaderOnce() throws Exception {
		LocalDate lastMonday = monday.minusWeeks(1);
		saved(IskurGroupTaskScope.UNIT, null, lastMonday, "Haftalık bülten", lastMonday.plusDays(3));
		saved(IskurGroupTaskScope.TEAM, media, lastMonday, "Sosyal medya takvimi", null);

		copy(coordinator, monday)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.tasks[*].title")
						.value(Matchers.containsInAnyOrder("Haftalık bülten", "Sosyal medya takvimi")))
				.andExpect(jsonPath("$.tasks[?(@.title == 'Haftalık bülten')].dueDate")
						.value(Matchers.contains(monday.plusDays(3).toString())));
		copy(coordinator, monday).andExpect(jsonPath("$.tasks.length()").value(2));

		assertThat(inbox(zeynep)).singleElement()
				.satisfies(notification -> assertThat(notification.getBody()).contains("2 haftalık görev"));
		assertThat(inbox(kaan)).singleElement()
				.satisfies(notification -> assertThat(notification.getBody()).contains("1 haftalık görev"));
		assertThat(inbox(deniz)).isEmpty();
	}

	@Test
	void theGuideMayGoUpToTwentyTwoAndAHalfHours() throws Exception {
		create(coordinator, IskurGroupTaskScope.UNIT, unit.getId(), monday, "Sınırın üstünde", 1380, null, false)
				.andExpect(status().isBadRequest());
		create(coordinator, IskurGroupTaskScope.UNIT, unit.getId(), monday, "Tam sınırda", 1350, null, false)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.tasks[*].estimatedMinutes").value(Matchers.contains(1350)));
	}

	@Test
	void refusesPastWeeksBadDatesOtherProgramsAndStudents() throws Exception {
		create(coordinator, IskurGroupTaskScope.UNIT, unit.getId(), monday.minusWeeks(1), "Geçmiş", null, null, false)
				.andExpect(status().isBadRequest());
		create(coordinator, IskurGroupTaskScope.UNIT, unit.getId(), monday.plusDays(1), "Pazartesi değil", null, null,
				false)
				.andExpect(status().isBadRequest());
		create(coordinator, IskurGroupTaskScope.UNIT, unit.getId(), monday, "Hafta dışı", null, monday.plusDays(7),
				false)
				.andExpect(status().isBadRequest());
		create(coordinator, IskurGroupTaskScope.UNIT, unit.getId(), monday, "Yarım adım", 75, null, false)
				.andExpect(status().isBadRequest());
		create(coordinator, IskurGroupTaskScope.TEAM, unit.getId(), monday, "Birim kimliği ekip diye", null, null,
				false)
				.andExpect(status().isNotFound());
		create(otherCoordinator, IskurGroupTaskScope.UNIT, unit.getId(), monday, "Başka program", null, null, false)
				.andExpect(status().is4xxClientError());
		create(zeynep, IskurGroupTaskScope.UNIT, unit.getId(), monday, "Öğrenci", null, null, false)
				.andExpect(status().is4xxClientError());
		assertThat(groupTaskRepository.findAll()).isEmpty();

		// A past week is a record: it shows, but it no longer changes.
		IskurGroupTask past = saved(IskurGroupTaskScope.UNIT, null, monday.minusWeeks(1), "Eski", null);
		list(coordinator, monday.minusWeeks(1))
				.andExpect(jsonPath("$.editable").value(false))
				.andExpect(jsonPath("$.tasks[0].title").value("Eski"));
		edit(coordinator, past.getId(), IskurGroupTaskScope.UNIT, unit.getId(), monday.minusWeeks(1), "Yeni")
				.andExpect(status().isBadRequest());
	}

	@Test
	void aLeaderMayStillMarkLastWeekButNotAnOlderOne() throws Exception {
		IskurGroupTask lastWeek = saved(IskurGroupTaskScope.TEAM, media, monday.minusWeeks(1), "Geçen hafta", null);
		IskurGroupTask older = saved(IskurGroupTaskScope.TEAM, media, monday.minusWeeks(2), "Daha eski", null);

		done(zeynep, lastWeek.getId(), null, null).andExpect(status().isOk());
		done(zeynep, older.getId(), null, null).andExpect(status().isBadRequest());
		reopen(zeynep, older.getId()).andExpect(status().isBadRequest());
		assignFrom(zeynep, mert, older.getId()).andExpect(status().isBadRequest());
		assignFrom(zeynep, mert, lastWeek.getId()).andExpect(status().isOk());
	}

	@Test
	void aLeaderSeesANextWeeksTaskButActsOnItOnlyOnceItsWeekStarts() throws Exception {
		create(coordinator, IskurGroupTaskScope.TEAM, media.getId(), monday.plusWeeks(1), "Gelecek hafta", null, null,
				false)
				.andExpect(status().isOk());
		UUID nextWeek = groupTaskRepository.findAll().getFirst().getId();

		mockMvc.perform(get("/api/iskur/team/group-tasks")
				.param("actorId", zeynep.getId().toString())
				.param("weekStart", monday.plusWeeks(1).toString())
				.with(signedInAs(zeynep)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.tasks[0].title").value("Gelecek hafta"));
		done(zeynep, nextWeek, null, null).andExpect(status().isBadRequest());
		reopen(zeynep, nextWeek).andExpect(status().isBadRequest());
		assignFrom(zeynep, mert, nextWeek).andExpect(status().isBadRequest());
	}

	@Test
	void aLongTitleIsCutInTheLeadersNotification() throws Exception {
		String title = "A".repeat(150);
		create(coordinator, IskurGroupTaskScope.TEAM, media.getId(), monday, title, null, null, false)
				.andExpect(status().isOk());

		assertThat(inbox(zeynep)).singleElement()
				.satisfies(notification -> assertThat(notification.getBody())
						.contains("A".repeat(99) + "…")
						.doesNotContain("A".repeat(100)));
	}

	@Test
	void aWeekMoreThanEightWeeksAheadIsRefused() throws Exception {
		create(coordinator, IskurGroupTaskScope.UNIT, unit.getId(), monday.plusWeeks(9), "Çok ileri", null, null,
				false)
				.andExpect(status().isBadRequest());
		create(coordinator, IskurGroupTaskScope.UNIT, unit.getId(), monday.plusWeeks(8), "Sekiz hafta", null, null,
				false)
				.andExpect(status().isOk());
	}

	@Test
	void anEditThatChangesNothingTellsNobody() throws Exception {
		UUID taskId = createdId(IskurGroupTaskScope.TEAM, media.getId(), "Aynı kalan", false);
		edit(coordinator, taskId, IskurGroupTaskScope.TEAM, media.getId(), monday, "Aynı kalan")
				.andExpect(status().isOk());
		assertThat(titles(zeynep)).containsExactly("Koordinatörden haftalık görev");
	}

	@Test
	void copyingBringsTwoSameTitledTasksOfLastWeekAlong() throws Exception {
		LocalDate lastMonday = monday.minusWeeks(1);
		saved(IskurGroupTaskScope.TEAM, media, lastMonday, "Ekip toplantısı", lastMonday.plusDays(1));
		saved(IskurGroupTaskScope.TEAM, media, lastMonday, "Ekip toplantısı", lastMonday.plusDays(3));

		copy(coordinator, monday).andExpect(jsonPath("$.tasks.length()").value(2));
		copy(coordinator, monday).andExpect(jsonPath("$.tasks.length()").value(2));
	}

	@Test
	void anArchivedProgramsTasksNoLongerChange() throws Exception {
		UUID taskId = createdId(IskurGroupTaskScope.TEAM, media.getId(), "Arşiv öncesi", false);
		program.setStatus(ProgramStatus.COMPLETED);
		programRepository.saveAndFlush(program);

		// An archived program is nobody's current one, so Ekibim no longer finds the leader's team.
		done(zeynep, taskId, null, null).andExpect(status().isNotFound());
		create(coordinator, IskurGroupTaskScope.UNIT, unit.getId(), monday, "Arşivde", null, null, false)
				.andExpect(status().isBadRequest());
		list(coordinator, monday).andExpect(jsonPath("$.editable").value(false));
	}

	// ---- Helpers ----

	private UUID createdId(IskurGroupTaskScope scope, UUID targetId, String title, boolean needsOutput)
			throws Exception {
		create(coordinator, scope, targetId, monday, title, 120, null, needsOutput).andExpect(status().isOk());
		return groupTaskRepository.findAll().stream()
				.filter(task -> task.getTitle().equals(title))
				.findFirst()
				.orElseThrow()
				.getId();
	}

	/** Straight into the table, for a past week the API no longer writes to. */
	private IskurGroupTask saved(IskurGroupTaskScope scope, IskurTeam team, LocalDate weekStart, String title,
			LocalDate due) {
		IskurGroupTask task = new IskurGroupTask(program.getId(), scope, unit.getId(),
				team == null ? null : team.getId(), weekStart, coordinator.getId(), Instant.now());
		task.setTitle(title);
		task.setKind(IskurTaskKind.TEAM_TASK);
		task.setDueDate(due);
		return groupTaskRepository.saveAndFlush(task);
	}

	private ResultActions create(AppUser actor, IskurGroupTaskScope scope, UUID targetId, LocalDate weekStart,
			String title, Integer estimate, LocalDate due, boolean needsOutput) throws Exception {
		return send(actor, post(BASE, program.getId()),
				body(actor, scope, targetId, weekStart, title, estimate, due, needsOutput));
	}

	private ResultActions edit(AppUser actor, UUID taskId, IskurGroupTaskScope scope, UUID targetId,
			LocalDate weekStart, String title) throws Exception {
		return send(actor, put(BASE + "/{taskId}", program.getId(), taskId),
				body(actor, scope, targetId, weekStart, title, 120, null, false));
	}

	private ResultActions copy(AppUser actor, LocalDate weekStart) throws Exception {
		return send(actor, post(BASE + "/copy-previous-week", program.getId()),
				"{\"actorId\":\"" + actor.getId() + "\",\"weekStart\":\"" + weekStart + "\"}");
	}

	private ResultActions list(AppUser actor, LocalDate weekStart) throws Exception {
		return mockMvc.perform(get(BASE, program.getId())
				.param("actorId", actor.getId().toString())
				.param("weekStart", weekStart.toString())
				.with(signedInAs(actor)));
	}

	private ResultActions teamTasks(AppUser actor) throws Exception {
		return mockMvc.perform(get("/api/iskur/team/group-tasks")
				.param("actorId", actor.getId().toString())
				.with(signedInAs(actor)));
	}

	private ResultActions done(AppUser actor, UUID taskId, String link, String note) throws Exception {
		return send(actor, put("/api/iskur/group-tasks/{taskId}/done", taskId),
				"{\"actorId\":\"" + actor.getId() + "\",\"outputLink\":" + quoted(link) + ",\"outputNote\":"
						+ quoted(note) + "}");
	}

	private ResultActions reopen(AppUser actor, UUID taskId) throws Exception {
		return mockMvc.perform(delete("/api/iskur/group-tasks/{taskId}/done", taskId)
				.param("actorId", actor.getId().toString())
				.with(signedInAs(actor)));
	}

	private ResultActions assignFrom(AppUser leader, AppUser assignee, UUID groupTaskId) throws Exception {
		return send(leader, post("/api/iskur/team/tasks"),
				"{\"actorId\":\"" + leader.getId() + "\",\"assigneeId\":\"" + assignee.getId()
						+ "\",\"title\":\"Görevden\",\"kind\":\"TEAM_TASK\",\"estimatedMinutes\":60,\"dueDate\":\""
						+ today + "\",\"needsOutput\":false,\"groupTaskId\":\"" + groupTaskId + "\"}");
	}

	private static String body(AppUser actor, IskurGroupTaskScope scope, UUID targetId, LocalDate weekStart,
			String title, Integer estimate, LocalDate due, boolean needsOutput) {
		return "{\"actorId\":\"" + actor.getId() + "\",\"scope\":\"" + scope + "\",\"targetId\":\"" + targetId
				+ "\",\"weekStart\":\"" + weekStart + "\",\"title\":\"" + title
				+ "\",\"kind\":\"EVENT\",\"estimatedMinutes\":" + estimate + ",\"dueDate\":"
				+ quoted(due == null ? null : due.toString()) + ",\"needsOutput\":" + needsOutput
				+ ",\"description\":\"Bilim ve Teknoloji Sohbetleri için\"}";
	}

	private static String quoted(String value) {
		return value == null ? "null" : "\"" + value + "\"";
	}

	private ResultActions send(AppUser actor, MockHttpServletRequestBuilder request, String body) throws Exception {
		return mockMvc.perform(request.with(signedInAs(actor))
				.contentType(MediaType.APPLICATION_JSON)
				.content(body));
	}

	private List<Notification> inbox(AppUser person) {
		return notificationRepository.findByRecipientIdOrderByCreatedAtDesc(person.getId());
	}

	private List<String> titles(AppUser person) {
		return inbox(person).stream().map(Notification::getTitle).toList();
	}

	private void place(AppUser who, IskurTeam into, IskurTeamRole role, AppUser leader) {
		IskurPlacement placement = new IskurPlacement(program.getId(), who.getId(), null, Instant.now());
		placement.setTeamId(into.getId());
		placement.setTeamRole(role);
		placement.setLeaderId(leader == null ? null : leader.getId());
		placement.setWeeklyDays((short) 3);
		placementRepository.saveAndFlush(placement);
	}

	private AppUser user(String name, UserRole role, Program joined) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@example.test");
		user.setRole(role);
		if (joined != null) {
			user.setProgramId(joined.getId());
		}
		AppUser saved = userRepository.saveAndFlush(user);
		if (joined != null && role == UserRole.MENTEE) {
			internEmailRepository.saveAndFlush(new IskurInternEmail(joined.getId(),
					saved.getEmail().toLowerCase(Locale.ROOT), null, Instant.now()));
		}
		return saved;
	}

	private Program program(String name, AppUser creator) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName(name);
		created.setCreatedBy(creator.getId());
		created.setCreatedAt(Instant.now());
		created.setStatus(ProgramStatus.ACTIVE);
		created.setProgramType(ProgramType.PEER_MENTORING);
		return programRepository.saveAndFlush(created);
	}
}
