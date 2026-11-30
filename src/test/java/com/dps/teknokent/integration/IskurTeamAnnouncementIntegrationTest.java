package com.dps.teknokent.integration;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.IskurTeamRole;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.IskurAnnounceRequest;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurTeam;
import com.dps.teknokent.entity.IskurTeamChangeRequest;
import com.dps.teknokent.entity.IskurUnit;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.entity.OfficeHoursMailOutbox;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurTeamAnnouncementRepository;
import com.dps.teknokent.repository.IskurTeamChangeRequestRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
import com.dps.teknokent.repository.IskurUnitRepository;
import com.dps.teknokent.repository.NotificationRepository;
import com.dps.teknokent.repository.OfficeHoursMailOutboxRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.service.IskurTeamAnnouncementService;
import com.dps.teknokent.service.MailDroppedEvent;
import com.dps.teknokent.service.MailTransport;
import com.dps.teknokent.service.OfficeHoursMailOutboxService;

import jakarta.persistence.EntityManager;

/** "Ekipleri duyur" through the real security chain: who hears what, and that nobody hears about one team twice. */
@SpringBootTest(properties = { "app.edition=ODTU", "app.notifications.reminders.enabled=false",
		"app.mail.skip-domains=hocam-test.metu.edu.tr" })
@AutoConfigureMockMvc
@Transactional
class IskurTeamAnnouncementIntegrationTest {

	private static final String BASE = "/api/coordinator/programs/{programId}/iskur";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private IskurTeamAnnouncementService announcementService;
	@Autowired
	private AppUserRepository users;
	@Autowired
	private ProgramRepository programs;
	@Autowired
	private IskurUnitRepository units;
	@Autowired
	private IskurTeamRepository teams;
	@Autowired
	private IskurPlacementRepository placements;
	@Autowired
	private IskurTeamAnnouncementRepository announcements;
	@Autowired
	private IskurTeamChangeRequestRepository teamChanges;
	@Autowired
	private NotificationRepository notifications;
	@Autowired
	private OfficeHoursMailOutboxRepository outbox;
	@Autowired
	private OfficeHoursMailOutboxService outboxService;
	@Autowired
	private EntityManager entityManager;
	@MockitoBean
	private MailTransport transport;

	private AppUser coordinator;
	private Program program;
	private IskurUnit creative;
	private IskurTeam media;
	private IskurTeam digital;
	private IskurTeam events;
	private AppUser ayse;
	private AppUser burak;
	private AppUser ceren;

	@BeforeEach
	void setUp() {
		mail(true);
		coordinator = user("Selin Er", UserRole.COORDINATOR, null, "example.test");
		program = new Program();
		program.setId(UUID.randomUUID());
		program.setName("İŞKUR Güz 2026");
		program.setCreatedBy(coordinator.getId());
		program.setCreatedAt(Instant.now());
		program.setStatus(ProgramStatus.ACTIVE);
		program.setProgramType(ProgramType.PEER_MENTORING);
		programs.saveAndFlush(program);
		creative = unit("Kreatif");
		media = team(creative, "Medya");
		digital = team(creative, "Dijital");
		events = team(unit("Etki"), "Etkinlik");
		ayse = user("Ayşe Yıldız", UserRole.MENTEE, program, "example.test");
		burak = user("Burak Tan", UserRole.MENTEE, program, "example.test");
		ceren = user("Ceren Su", UserRole.MENTEE, program, "example.test");
	}

	@Test
	void placingTellsNobodyAndAnnouncingTellsEachPlacedInternOnce() throws Exception {
		place(ayse, media, IskurTeamRole.LEADER, null);
		place(burak, media, IskurTeamRole.MEMBER, ayse);
		assertThat(bells(ayse)).isEmpty();
		assertThat(bells(burak)).isEmpty();

		announce("{}").andExpect(status().isOk())
				.andExpect(jsonPath("$.mailOn").value(true))
				.andExpect(jsonPath("$..people[*].announcement.state").value(Matchers.contains("TOLD", "TOLD")))
				.andExpect(jsonPath("$..people[*].announcement.mail").value(Matchers.contains("WAITING", "WAITING")));

		assertThat(bells(ayse)).containsExactly("Ekibin belli oldu | Ekibin belli oldu: Medya.");
		assertThat(bells(burak)).containsExactly("Ekibin belli oldu | Ekibin belli oldu: Medya. Liderin: Ayşe Yıldız.");
		assertThat(bells(ceren)).isEmpty();
		OfficeHoursMailOutbox mail = mails(burak).getFirst();
		assertThat(mail.getSubject()).isEqualTo("Ekibin belli oldu: Medya");
		assertThat(mail.getBody()).startsWith("Merhaba Burak Tan,\n\nEkibin belli oldu: Medya. Liderin: Ayşe Yıldız.")
				.contains("/student");

		// Again, and with someone new: only the new one hears.
		place(ceren, digital, IskurTeamRole.MEMBER, null);
		announce("{}").andExpect(status().isOk());
		assertThat(bells(ayse)).hasSize(1);
		assertThat(bells(burak)).hasSize(1);
		assertThat(mails(burak)).hasSize(1);
		assertThat(bells(ceren)).containsExactly("Ekibin belli oldu | Ekibin belli oldu: Dijital.");
	}

	@Test
	void announcesOneTeamOneUnitOrEveryoneAndNeverTwoScopes() throws Exception {
		place(ayse, media, IskurTeamRole.MEMBER, null);
		place(burak, digital, IskurTeamRole.MEMBER, null);
		place(ceren, events, IskurTeamRole.MEMBER, null);

		announce("{\"teamId\":\"%s\",\"unitId\":\"%s\"}".formatted(media.getId(), creative.getId()))
				.andExpect(status().isBadRequest());
		announce("{\"teamId\":\"%s\"}".formatted(media.getId())).andExpect(status().isOk());
		assertThat(bells(ayse)).hasSize(1);
		assertThat(bells(burak)).isEmpty();

		announce("{\"unitId\":\"%s\"}".formatted(creative.getId())).andExpect(status().isOk());
		assertThat(bells(ayse)).hasSize(1);
		assertThat(bells(burak)).hasSize(1);
		assertThat(bells(ceren)).isEmpty();

		announce("{}").andExpect(status().isOk());
		assertThat(bells(ceren)).hasSize(1);
	}

	@Test
	void whoeverWasToldAboutAnotherTeamHearsItChangedAndTheOldMailNeverGoes() throws Exception {
		ayse.setPreferredLanguage(AppLanguage.EN);
		users.saveAndFlush(ayse);
		place(ayse, media, IskurTeamRole.MEMBER, null);
		announce("{}").andExpect(status().isOk());

		place(ayse, digital, IskurTeamRole.MEMBER, null);
		assertThat(outbox.count()).isZero();
		workspace().andExpect(jsonPath("$..people[0].announcement.state").value("TEAM_CHANGED"))
				.andExpect(jsonPath("$..people[0].announcement.mail").value("FAILED"));

		announce("{}").andExpect(status().isOk())
				.andExpect(jsonPath("$..people[0].announcement.mail").value("WAITING"));
		assertThat(bells(ayse)).containsExactlyInAnyOrder("Your team is set | Your team: Medya.",
				"Your team changed | Your new team: Dijital.");
		assertThat(mails(ayse)).extracting(OfficeHoursMailOutbox::getSubject).containsExactly("Your new team: Dijital");
	}

	@Test
	void takenOutAndPutBackInTheSameTeamHearsNothingMore() throws Exception {
		place(ayse, media, IskurTeamRole.MEMBER, null);
		announce("{}").andExpect(status().isOk());
		unplace(ayse);
		place(ayse, media, IskurTeamRole.MEMBER, null);
		announce("{}").andExpect(status().isOk());
		assertThat(bells(ayse)).hasSize(1);

		unplace(ayse);
		place(ayse, events, IskurTeamRole.MEMBER, null);
		announce("{}").andExpect(status().isOk());
		assertThat(bells(ayse)).hasSize(2).contains("Ekibin değişti | Ekibin değişti: Etkinlik.");
	}

	@Test
	void anApprovedTeamChangeCountsAsTold() throws Exception {
		place(ayse, media, IskurTeamRole.MEMBER, null);
		announce("{}").andExpect(status().isOk());
		teamChanges.saveAndFlush(new IskurTeamChangeRequest(program.getId(), ayse.getId(), media.getId(), "Başka ilgi",
				Instant.now()));

		place(ayse, digital, IskurTeamRole.MEMBER, null);
		assertThat(outbox.count()).isZero();
		announce("{}").andExpect(status().isOk())
				.andExpect(jsonPath("$..people[0].announcement.state").value("TOLD"));

		assertThat(bells(ayse)).hasSize(2)
				.contains("Ekibin değişti | Koordinatörün talebini kabul etti; yeni ekibin Dijital.");
		assertThat(mails(ayse)).isEmpty();
	}

	@Test
	void aFinalPlacementIsAnnouncedLikeAProvisionalOneAndFinalizingTellsNobody() throws Exception {
		place(ayse, media, IskurTeamRole.MEMBER, null);
		send(post(BASE + "/placements/finalize", program.getId()), "{}").andExpect(status().isOk());
		assertThat(bells(ayse)).isEmpty();

		announce("{}").andExpect(status().isOk());
		assertThat(bells(ayse)).hasSize(1);
	}

	@Test
	void withMailOffOnlyTheBellRingsAndSwitchingItOnLaterSendsNothing() throws Exception {
		mail(false);
		place(ayse, media, IskurTeamRole.MEMBER, null);
		announce("{}").andExpect(status().isOk())
				.andExpect(jsonPath("$.mailOn").value(false))
				.andExpect(jsonPath("$..people[0].announcement.mail").value("NONE"));
		assertThat(bells(ayse)).hasSize(1);

		mail(true);
		announce("{}").andExpect(status().isOk());
		assertThat(bells(ayse)).hasSize(1);
		assertThat(outbox.count()).isZero();
	}

	@Test
	void aTestAccountGetsTheBellButNoMailAndSomeoneWhoLeftTheProgramNothing() throws Exception {
		AppUser test = user("Test Öğrenci", UserRole.MENTEE, program, "hocam-test.metu.edu.tr");
		place(test, media, IskurTeamRole.MEMBER, null);
		place(ayse, media, IskurTeamRole.MEMBER, null);
		ayse.setStatus(UserAccountStatus.REJECTED);
		users.saveAndFlush(ayse);

		announce("{}").andExpect(status().isOk())
				.andExpect(jsonPath("$..people[?(@.fullName == 'Ayşe Yıldız')].announcement.state")
						.value(Matchers.contains("NOT_AN_INTERN")));
		assertThat(bells(test)).hasSize(1);
		assertThat(bells(ayse)).isEmpty();
		assertThat(outbox.count()).isZero();
	}

	@Test
	void aMailThatWasGivenUpOnShowsAsFailedAndASentOneAsSent() throws Exception {
		place(ayse, media, IskurTeamRole.MEMBER, null);
		announce("{}").andExpect(status().isOk());
		UUID mailId = mails(ayse).getFirst().getId();
		outbox.deleteAll();
		outbox.flush();
		workspace().andExpect(jsonPath("$..people[0].announcement.mail").value("SENT"));

		announcementService.onMailDropped(new MailDroppedEvent(UUID.randomUUID()));
		workspace().andExpect(jsonPath("$..people[0].announcement.mail").value("SENT"));
		announcementService.onMailDropped(new MailDroppedEvent(mailId));
		entityManager.clear();
		workspace().andExpect(jsonPath("$..people[0].announcement.mail").value("FAILED"));
	}

	@Test
	void aMailTheServerRefusesEveryTimeEndsUpFailedOnTheScreen() throws Exception {
		place(ayse, media, IskurTeamRole.MEMBER, null);
		announce("{}").andExpect(status().isOk());
		when(transport.send(any(), any(), any(), any())).thenReturn(false);
		Instant now = Instant.now().plusNanos(1);
		for (int attempt = 1; attempt <= 6; attempt++) {
			workspace().andExpect(jsonPath("$..people[0].announcement.mail").value("WAITING"));
			// Read from the database, as the job does: it keeps fewer digits of a time than a Linux clock gives, and
			// the
			// claim compares them.
			entityManager.flush();
			entityManager.clear();
			now = now.plus(Duration.ofHours(4));
			outboxService.deliverDue(now);
		}
		entityManager.flush();
		entityManager.clear();
		workspace().andExpect(jsonPath("$..people[0].announcement.mail").value("FAILED"));
		assertThat(outbox.count()).isZero();
	}

	@Test
	void onlyTheProgramsCoordinatorsMayAnnounceAndNotInAnArchivedProgram() throws Exception {
		place(ayse, media, IskurTeamRole.MEMBER, null);
		AppUser other = user("Başka Koordinatör", UserRole.COORDINATOR, null, "example.test");
		for (AppUser stranger : List.of(other, ayse)) {
			mockMvc.perform(post(BASE + "/placements/announce", program.getId()).with(signedInAs(stranger))
					.contentType(MediaType.APPLICATION_JSON).content("{}"))
					.andExpect(status().is4xxClientError());
		}
		mockMvc.perform(post(BASE + "/placements/announce", program.getId())
				.contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().is4xxClientError());

		program.setStatus(ProgramStatus.COMPLETED);
		programs.saveAndFlush(program);
		announce("{}").andExpect(status().isBadRequest());
		assertThat(bells(ayse)).isEmpty();
	}

	/** Committed data, so two threads really meet at the program lock; cleaned up by hand. */
	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	void twoPressesAtOnceTellEachInternOnce() throws Exception {
		Instant now = Instant.now();
		for (AppUser intern : List.of(ayse, burak, ceren)) {
			IskurPlacement placement = new IskurPlacement(program.getId(), intern.getId(), coordinator.getId(), now);
			placement.setTeamId(media.getId());
			placement.setTeamRole(IskurTeamRole.MEMBER);
			placements.saveAndFlush(placement);
		}
		CountDownLatch start = new CountDownLatch(1);
		try (ExecutorService presses = Executors.newFixedThreadPool(2)) {
			List<Future<?>> running = List.of(presses.submit(() -> press(start)), presses.submit(() -> press(start)));
			start.countDown();
			for (Future<?> press : running) {
				press.get();
			}
			for (AppUser intern : List.of(ayse, burak, ceren)) {
				assertThat(bells(intern)).hasSize(1);
				assertThat(mails(intern)).hasSize(1);
			}
		} finally {
			outbox.deleteAll(outbox.findAll().stream().filter(mail -> List.of(ayse, burak, ceren).stream()
					.anyMatch(intern -> intern.getEmail().equals(mail.getToAddress()))).toList());
			for (AppUser intern : List.of(ayse, burak, ceren)) {
				notifications.deleteAll(notifications.findByRecipientIdOrderByCreatedAtDesc(intern.getId()));
			}
			announcements.deleteAll(announcements.findByProgramId(program.getId()));
			placements.deleteAll(placements.findByProgramId(program.getId()));
			teams.deleteAll(List.of(media, digital, events));
			units.deleteAll(units.findByProgramIdOrderBySortOrderAscCreatedAtAsc(program.getId()));
			users.deleteAll(List.of(ayse, burak, ceren));
			programs.delete(program);
			users.delete(coordinator);
		}
	}

	private void press(CountDownLatch start) {
		try {
			start.await();
		} catch (InterruptedException interrupted) {
			throw new IllegalStateException(interrupted);
		}
		announcementService.announce(coordinator.getId(), program.getId(), new IskurAnnounceRequest(null, null, null));
	}

	private void mail(boolean on) {
		when(transport.readyWith(anyString())).thenReturn(on);
		when(transport.send(any(), any(), any(), any())).thenReturn(on);
	}

	private List<String> bells(AppUser user) {
		return notifications.findByRecipientIdOrderByCreatedAtDesc(user.getId()).stream()
				.map((Notification bell) -> bell.getTitle() + " | " + bell.getBody())
				.toList();
	}

	private List<OfficeHoursMailOutbox> mails(AppUser user) {
		return outbox.findAll().stream().filter(mail -> mail.getToAddress().equals(user.getEmail())).toList();
	}

	private ResultActions workspace() throws Exception {
		return mockMvc.perform(get(BASE + "/workspace", program.getId()).with(signedInAs(coordinator)))
				.andExpect(status().isOk());
	}

	private ResultActions announce(String body) throws Exception {
		return send(post(BASE + "/placements/announce", program.getId()), body);
	}

	private void place(AppUser who, IskurTeam team, IskurTeamRole role, AppUser leader) throws Exception {
		send(put(BASE + "/placements/{userId}", program.getId(), who.getId()),
				"{\"teamId\":\"%s\",\"role\":\"%s\",\"leaderId\":%s,\"weeklyDays\":2}".formatted(team.getId(), role,
						leader == null ? "null" : "\"" + leader.getId() + "\""))
				.andExpect(status().isOk());
	}

	private void unplace(AppUser who) throws Exception {
		send(delete(BASE + "/placements/{userId}", program.getId(), who.getId()), "{}").andExpect(status().isOk());
	}

	private ResultActions send(
			MockHttpServletRequestBuilder request, String body)
			throws Exception {
		return mockMvc.perform(request.with(signedInAs(coordinator)).contentType(MediaType.APPLICATION_JSON)
				.content(body));
	}

	private IskurUnit unit(String name) {
		return units.saveAndFlush(new IskurUnit(program.getId(), name, 0, coordinator.getId(), Instant.now()));
	}

	private IskurTeam team(IskurUnit unit, String name) {
		return teams.saveAndFlush(new IskurTeam(unit, name, 0, Instant.now()));
	}

	private AppUser user(String name, UserRole role, Program joined, String domain) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@" + domain);
		user.setRole(role);
		if (joined != null) {
			user.setProgramId(joined.getId());
		}
		return users.saveAndFlush(user);
	}
}
