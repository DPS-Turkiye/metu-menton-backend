package com.dps.teknokent.integration;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.IdentityKind;
import com.dps.teknokent.domain.InstitutionDataSource;
import com.dps.teknokent.domain.IskurReportFrequency;
import com.dps.teknokent.domain.IskurTeamRole;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.PeerActivityType;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.InstitutionPerson;
import com.dps.teknokent.entity.IskurInternEmail;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurReportFrequencyChange;
import com.dps.teknokent.entity.IskurTeam;
import com.dps.teknokent.entity.IskurUnit;
import com.dps.teknokent.entity.IskurWorkWeek;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.PeerActivity;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.InstitutionPersonRepository;
import com.dps.teknokent.repository.IskurInternEmailRepository;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurReportFrequencyRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
import com.dps.teknokent.repository.IskurUnitRepository;
import com.dps.teknokent.repository.IskurWorkDayRepository;
import com.dps.teknokent.repository.IskurWorkWeekRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.NotificationRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.PeerActivityRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.service.IskurWeekReminderService;
import com.dps.teknokent.service.MailService;
import com.dps.teknokent.service.PeerReportCalendar;

/**
 * Sending the work log by day, by week or both, through the ODTÜ edition's security chain and H2. "Now" is Thursday
 * 19 November 2026; the week starts on Monday the 16th.
 */
@SpringBootTest(properties = "app.edition=ODTU")
@AutoConfigureMockMvc
@Transactional
class IskurReportFrequencyIntegrationTest {

	private static final Instant NOW = Instant.parse("2026-11-19T12:00:00Z");
	private static final LocalDate MONDAY = LocalDate.of(2026, 11, 16);
	private static final LocalDate NEXT_MONDAY = LocalDate.of(2026, 11, 23);
	private static final String TUESDAY = "2026-11-17";
	private static final String WEDNESDAY = "2026-11-18";
	private static final String THURSDAY = "2026-11-19";
	private static final String FREQUENCY = "/api/coordinator/programs/{id}/iskur/weeks/frequency";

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
	private IskurInternEmailRepository internEmailRepository;
	@Autowired
	private IskurPlacementRepository placementRepository;
	@Autowired
	private IskurReportFrequencyRepository frequencyRepository;
	@Autowired
	private IskurWorkWeekRepository weekRepository;
	@Autowired
	private IskurWorkDayRepository dayRepository;
	@Autowired
	private PeerActivityRepository activityRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private MentorshipRequestRepository mentorshipRequestRepository;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private InstitutionPersonRepository institutionPersonRepository;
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
	private AppUser mert;
	private AppUser otherLeader;

	@BeforeEach
	void setUp() {
		at(NOW);
		doReturn(true).when(mailService).reaches(anyString());
		doNothing().when(mailService).sendOptionalAfterCommit(any(AppUser.class), any(NotificationCategory.class),
				anyString(), anyString());
		coordinator = user("Selin Er", UserRole.COORDINATOR);
		program = new Program();
		program.setId(UUID.randomUUID());
		program.setName("İŞKUR Güz 2026");
		program.setCreatedBy(coordinator.getId());
		program.setCreatedAt(NOW);
		program.setStatus(ProgramStatus.ACTIVE);
		program.setProgramType(ProgramType.PEER_MENTORING);
		program = programRepository.saveAndFlush(program);
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(program.getId());
		link.setUserId(coordinator.getId());
		link.setAddedBy(coordinator.getId());
		link.setCreatedAt(NOW);
		programCoordinatorRepository.saveAndFlush(link);
		IskurUnit unit = unitRepository.saveAndFlush(
				new IskurUnit(program.getId(), "Kreatif ve Dijital Üretim", 0, coordinator.getId(), NOW));
		IskurTeam media = teamRepository.saveAndFlush(new IskurTeam(unit, "Medya ve Kreatif Üretim", 0, NOW));
		IskurTeam digital = teamRepository.saveAndFlush(new IskurTeam(unit, "Dijital Dönüşüm", 1, NOW));
		zeynep = intern("Zeynep Kaya");
		mert = intern("Mert Demir");
		otherLeader = intern("Kaan Yurt");
		place(zeynep, media, IskurTeamRole.LEADER, null);
		place(mert, media, IskurTeamRole.MEMBER, zeynep);
		place(otherLeader, digital, IskurTeamRole.LEADER, null);
	}

	@Test
	void aProgramSendsWeeksUntilTheChosenOptionStartsOnTheNextMonday() throws Exception {
		send(coordinator, get(FREQUENCY, program.getId()), null)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.current").value("WEEKLY"))
				.andExpect(jsonPath("$.upcoming").doesNotExist())
				.andExpect(jsonPath("$.changesFrom").value("2026-11-23"));

		choose(coordinator, "DAILY").andExpect(status().isOk())
				.andExpect(jsonPath("$.current").value("WEEKLY"))
				.andExpect(jsonPath("$.upcoming.frequency").value("DAILY"))
				.andExpect(jsonPath("$.upcoming.from").value("2026-11-23"));

		// This week is still a weekly one, and the member can see what comes.
		save(mert, MONDAY, line(TUESDAY, "Afiş", 60))
				.andExpect(jsonPath("$.frequency").value("WEEKLY"))
				.andExpect(jsonPath("$.upcomingFrequency.frequency").value("DAILY"))
				.andExpect(jsonPath("$.days").isEmpty())
				.andExpect(jsonPath("$.approvedTotals").doesNotExist())
				.andExpect(jsonPath("$.canSubmit").value(true));
		submitDay(mert, MONDAY, TUESDAY).andExpect(status().isConflict());

		// From Monday the days are sent; the week before still goes as a week, however late.
		at(Instant.parse("2026-11-24T12:00:00Z"));
		save(mert, NEXT_MONDAY, line("2026-11-24", "Video", 60)).andExpect(jsonPath("$.frequency").value("DAILY"))
				.andExpect(jsonPath("$.upcomingFrequency").doesNotExist())
				.andExpect(jsonPath("$.canSubmit").value(false));
		submitWeek(mert, NEXT_MONDAY).andExpect(status().isConflict());
		submitDay(mert, NEXT_MONDAY, "2026-11-24").andExpect(status().isOk());
		submitWeek(mert, MONDAY).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUBMITTED"));
	}

	@Test
	void aLaterChoiceReplacesTheWaitingOneAndTodaysOptionTakesItBack() throws Exception {
		choose(coordinator, "DAILY").andExpect(status().isOk());
		choose(coordinator, "BOTH").andExpect(jsonPath("$.upcoming.frequency").value("BOTH"));
		assertThat(frequencyRepository.findByProgramIdOrderByEffectiveFromAsc(program.getId())).singleElement()
				.satisfies(change -> assertThat(change.getEffectiveFrom()).isEqualTo(NEXT_MONDAY));

		choose(coordinator, "WEEKLY").andExpect(jsonPath("$.upcoming").doesNotExist());
		assertThat(frequencyRepository.findAll()).isEmpty();
	}

	@Test
	void onlyTheProgramsCoordinatorsChooseAndNotOnceItIsArchived() throws Exception {
		choose(mert, "DAILY").andExpect(status().isBadRequest());
		choose(zeynep, "DAILY").andExpect(status().isBadRequest());
		choose(user("Başka Koordinatör", UserRole.COORDINATOR), "DAILY").andExpect(status().isBadRequest());
		send(coordinator, put(FREQUENCY, program.getId()), "{}").andExpect(status().isBadRequest());
		program.setStatus(ProgramStatus.COMPLETED);
		programRepository.saveAndFlush(program);
		choose(coordinator, "DAILY").andExpect(status().isBadRequest());
		assertThat(frequencyRepository.findAll()).isEmpty();
	}

	@Test
	void inDailyTheLeaderApprovesSeveralDaysAtOnceAndOnlyThoseHoursCount() throws Exception {
		runs(IskurReportFrequency.DAILY);
		save(mert, MONDAY, line("2026-11-16", "Toplantı", 30), line(TUESDAY, "Afiş", 120),
				line(WEDNESDAY, "Video", 60), line(THURSDAY, "Metin", 45))
				.andExpect(jsonPath("$.days[*].date")
						.value(Matchers.contains("2026-11-16", TUESDAY, WEDNESDAY, THURSDAY)))
				// Today is not over, so it is not missed.
				.andExpect(jsonPath("$.days[*].missed").value(Matchers.contains(true, true, true, false)))
				.andExpect(jsonPath("$.approvedTotals.teamMinutes").value(0));
		submitDay(mert, MONDAY, TUESDAY).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("DRAFT"))
				.andExpect(jsonPath("$.days[1].status").value("SUBMITTED"))
				.andExpect(jsonPath("$.days[1].editable").value(false))
				.andExpect(jsonPath("$.days[1].canSubmit").value(false))
				.andExpect(jsonPath("$.days[2].editable").value(true));
		submitDay(mert, MONDAY, WEDNESDAY).andExpect(status().isOk());
		submitDay(mert, MONDAY, WEDNESDAY).andExpect(status().isConflict());
		assertThat(notificationsOf(zeynep)).hasSize(2);

		UUID weekId = weekOf(mert).getId();
		// Only the sent days open: Monday shows as missed, without its time or its line, and today's draft not at all.
		leaderWeek(zeynep, weekId).andExpect(status().isOk())
				.andExpect(jsonPath("$.frequency").value("DAILY"))
				.andExpect(jsonPath("$.canDecide").value(false))
				.andExpect(jsonPath("$.team[*].title").value(Matchers.contains("Afiş", "Video")))
				.andExpect(jsonPath("$.days[0].missed").value(true))
				.andExpect(jsonPath("$.days[0].status").doesNotExist())
				.andExpect(jsonPath("$.days[0].totals.teamMinutes").value(0))
				.andExpect(jsonPath("$.days[*].canDecide").value(Matchers.contains(false, true, true)))
				.andExpect(jsonPath("$.queue[0].status").value("SUBMITTED"))
				.andExpect(jsonPath("$.queue[0].days.waiting").value(2))
				.andExpect(jsonPath("$.queue[0].days.missed").value(1))
				.andExpect(jsonPath("$.queue[0].teamMinutes").value(0));

		// One day that is not waiting refuses the whole request.
		decideDays(zeynep, weekId, "APPROVE", null, "2026-11-16", TUESDAY).andExpect(status().isConflict());
		decideDays(zeynep, weekId, "APPROVE", null, TUESDAY, WEDNESDAY, WEDNESDAY).andExpect(status().isOk())
				.andExpect(jsonPath("$.totals.teamMinutes").value(180))
				.andExpect(jsonPath("$.days[1].decision.decision").value("APPROVE"))
				.andExpect(jsonPath("$.queue[0].status").value("APPROVED"))
				.andExpect(jsonPath("$.queue[0].days.approved").value(2))
				.andExpect(jsonPath("$.queue[0].teamMinutes").value(180))
				.andExpect(jsonPath("$.history[*].date")
						.value(Matchers.contains(TUESDAY, WEDNESDAY, TUESDAY, WEDNESDAY)));
		// One notification for the two days.
		assertThat(notificationsOf(mert)).singleElement().satisfies(notification -> {
			assertThat(notification.getBody()).contains("17.11, 18.11");
			assertThat(notification.getHref()).isEqualTo("/student/work-log?view=daily&week=2026-11-16");
		});

		// The missed Monday can still be sent, and the approved days stay as they were.
		save(mert, MONDAY, line("2026-11-16", "Toplantı", 40)).andExpect(status().isOk())
				.andExpect(jsonPath("$.entries[*].title").value(Matchers.contains("Toplantı", "Afiş", "Video")))
				.andExpect(jsonPath("$.totals.teamMinutes").value(220))
				.andExpect(jsonPath("$.approvedTotals.teamMinutes").value(180));
		save(mert, MONDAY, line(TUESDAY, "Gizli ek", 200)).andExpect(status().isConflict());
		submitDay(mert, MONDAY, "2026-11-16").andExpect(status().isOk());
	}

	@Test
	void aDaySentBackOpensAloneAndARejectedOneCanBeObjectedToOnce() throws Exception {
		runs(IskurReportFrequency.DAILY);
		save(mert, MONDAY, line(TUESDAY, "Afiş", 120), line(WEDNESDAY, "Video", 60));
		submitDay(mert, MONDAY, TUESDAY);
		submitDay(mert, MONDAY, WEDNESDAY);
		UUID weekId = weekOf(mert).getId();
		decideDays(zeynep, weekId, "REVISION", null, TUESDAY).andExpect(status().isBadRequest());
		decideDays(zeynep, weekId, "REVISION", "Çıktı eksik", TUESDAY).andExpect(status().isOk());
		decideDays(zeynep, weekId, "REJECT", "Yapılmadı", WEDNESDAY).andExpect(status().isOk());

		save(mert, MONDAY, line(TUESDAY, "Afiş v2", 90)).andExpect(status().isOk())
				.andExpect(jsonPath("$.days[0].decision.reason").value("Çıktı eksik"))
				.andExpect(jsonPath("$.days[0].canSubmit").value(true))
				.andExpect(jsonPath("$.days[1].status").value("REJECTED"))
				.andExpect(jsonPath("$.days[1].canSubmit").value(false));
		submitDay(mert, MONDAY, TUESDAY).andExpect(status().isOk())
				.andExpect(jsonPath("$.days[0].status").value("SUBMITTED"))
				.andExpect(jsonPath("$.days[0].decision").doesNotExist());

		objectToDay(mert, TUESDAY).andExpect(status().isConflict());
		objectToDay(mert, THURSDAY).andExpect(status().isConflict());
		objectToDay(mert, WEDNESDAY).andExpect(status().isOk())
				.andExpect(jsonPath("$.days[1].objection.text").value("Bağlantıyı paylaştım"))
				.andExpect(jsonPath("$.approvedTotals.teamMinutes").value(0));
		objectToDay(mert, WEDNESDAY).andExpect(status().isConflict());
		assertThat(notificationsOf(coordinator)).singleElement()
				.satisfies(notification -> assertThat(notification.getBody()).contains("2026-11-18"));
		assertThat(dayRepository.countObjectedAfter(List.of(program.getId()), NOW.minusSeconds(60))).isEqualTo(1);
		assertThat(dayRepository.lastDaySentOf(List.of(mert.getId()))).singleElement()
				.satisfies(moment -> assertThat(moment.at()).isEqualTo(NOW));
	}

	@Test
	void aDayNeedsLoggedWorkAndMentoringTimeIsEnough() throws Exception {
		runs(IskurReportFrequency.DAILY);
		submitDay(mert, MONDAY, TUESDAY).andExpect(status().isBadRequest());
		submitDay(mert, MONDAY, "2026-11-20").andExpect(status().isBadRequest());
		submitDay(mert, MONDAY, "2026-11-15").andExpect(status().isBadRequest());
		assertThat(dayRepository.findAll()).isEmpty();

		mentoring(mert, LocalDate.parse(TUESDAY), 25);
		submitDay(mert, MONDAY, TUESDAY).andExpect(status().isOk())
				.andExpect(jsonPath("$.days.length()").value(1))
				.andExpect(jsonPath("$.days[0].totals.mentoringMinutes").value(25));
		decideDays(zeynep, weekOf(mert).getId(), "APPROVE", null, TUESDAY).andExpect(status().isOk())
				.andExpect(jsonPath("$.totals.mentoringMinutes").value(25))
				.andExpect(jsonPath("$.mentoring.days.length()").value(1));
	}

	@Test
	void inDailyASentDaysMentoringTimeIsFixedUntilTheDayIsSentBack() throws Exception {
		runs(IskurReportFrequency.DAILY);
		becomePeerMentor(mert);
		Meeting session = session(mert, Instant.parse("2026-11-17T09:00:00Z"));
		mentoring(mert, LocalDate.parse(TUESDAY), 25);
		mentoring(mert, LocalDate.parse(WEDNESDAY), 10);
		UUID tuesdays = activityOn(TUESDAY);
		UUID wednesdays = activityOn(WEDNESDAY);
		submitDay(mert, MONDAY, TUESDAY).andExpect(status().isOk())
				.andExpect(jsonPath("$.days[0].totals.mentoringMinutes").value(55));
		UUID weekId = weekOf(mert).getId();

		// Waiting for the leader, then approved: closed either way, and no other day's activity can move in or out.
		for (String decision : new String[] { null, "APPROVE" }) {
			if (decision != null) {
				decideDays(zeynep, weekId, decision, null, TUESDAY).andExpect(status().isOk());
			}
			addActivity(mert, TUESDAY, 40).andExpect(status().isConflict())
					.andExpect(jsonPath("$.message").value(Matchers.containsString("İŞKUR")));
			changeActivity(mert, tuesdays, TUESDAY, 40).andExpect(status().isConflict());
			changeActivity(mert, tuesdays, WEDNESDAY, 25).andExpect(status().isConflict());
			changeActivity(mert, wednesdays, TUESDAY, 10).andExpect(status().isConflict());
			removeActivity(mert, tuesdays).andExpect(status().isConflict());
			saveReport(mert, session, 90).andExpect(status().isConflict());
			send(mert, post("/api/meetings/{id}/no-show", session.getId()), null).andExpect(status().isConflict());
			logSession(mert, session, "2026-11-17T09:00:00Z", 90).andExpect(status().isConflict());
			logSession(mert, session, "2026-11-18T09:00:00Z", 30).andExpect(status().isConflict());
			send(mert, delete("/api/meetings/{id}", session.getId()), null).andExpect(status().isConflict());
			createSession(mert, session, "2026-11-17T13:00:00Z").andExpect(status().isConflict());
		}
		session.setStatus(MeetingStatus.SCHEDULED);
		meetingRepository.saveAndFlush(session);
		send(mert, post("/api/meetings/{id}/reschedule-proposals", session.getId()),
				"{\"scheduledAt\":\"%s\"}".formatted(Instant.now().plus(Duration.ofDays(7))))
				.andExpect(status().isConflict());

		// What does not change the day's time still goes: the session's report, the daily report, another day.
		saveReport(mert, session, 30).andExpect(status().isOk());
		send(mert, put("/api/peer-mentoring/reports/days/{date}", TUESDAY), "{\"didToday\":\"Görüşme\"}")
				.andExpect(status().isOk());
		changeActivity(mert, wednesdays, WEDNESDAY, 15).andExpect(status().isOk());
	}

	@Test
	void inDailyNoSessionComesIntoASentDayAndAnAdminCanStillDeleteOne() throws Exception {
		runs(IskurReportFrequency.DAILY);
		becomePeerMentor(mert);
		Meeting missed = session(mert, Instant.parse("2026-11-17T09:00:00Z"));
		missed.setNoShowAt(NOW);
		meetingRepository.saveAndFlush(missed);
		Meeting held = session(mert, Instant.parse("2026-11-18T09:00:00Z"));
		mentoring(mert, LocalDate.parse(TUESDAY), 25);
		submitDay(mert, MONDAY, TUESDAY).andExpect(status().isOk());

		send(mert, delete("/api/meetings/{id}/no-show", missed.getId()), null).andExpect(status().isConflict());
		logSession(mert, held, "2026-11-17T09:00:00Z", 30).andExpect(status().isConflict());
		// Wednesday is still open, so its session can move within it.
		logSession(mert, held, "2026-11-18T10:00:00Z", 45).andExpect(status().is2xxSuccessful());

		submitDay(mert, MONDAY, WEDNESDAY).andExpect(status().isOk());
		send(user("Yönetici", UserRole.ADMIN), delete("/api/meetings/{id}", held.getId()), null)
				.andExpect(status().isNoContent());
	}

	@Test
	void aWeeklyProgramsMentoringTimeIsNotHeldByASentWeek() throws Exception {
		becomePeerMentor(mert);
		save(mert, MONDAY, line(TUESDAY, "Afiş", 60));
		submitWeek(mert, MONDAY).andExpect(status().isOk());
		addActivity(mert, TUESDAY, 40).andExpect(status().isCreated());
	}

	@Test
	void theMentoringTimeOfADaySentBackOpensAgain() throws Exception {
		runs(IskurReportFrequency.DAILY);
		becomePeerMentor(mert);
		mentoring(mert, LocalDate.parse(TUESDAY), 25);
		submitDay(mert, MONDAY, TUESDAY).andExpect(status().isOk());
		decideDays(zeynep, weekOf(mert).getId(), "REVISION", "Süre eksik", TUESDAY).andExpect(status().isOk());
		addActivity(mert, TUESDAY, 40).andExpect(status().isCreated());
		removeActivity(mert, activityRepository.findAll().getFirst().getId()).andExpect(status().isNoContent());
	}

	@Test
	void inBothASentDaysMentoringTimeStaysOpen() throws Exception {
		runs(IskurReportFrequency.BOTH);
		becomePeerMentor(mert);
		mentoring(mert, LocalDate.parse(TUESDAY), 25);
		submitDay(mert, MONDAY, TUESDAY).andExpect(status().isOk());
		addActivity(mert, TUESDAY, 40).andExpect(status().isCreated());
	}

	@Test
	void theQueueNamesTheMissedDaysOfAWeekWithNothingSent() throws Exception {
		runs(IskurReportFrequency.DAILY);
		save(mert, MONDAY, line("2026-11-16", "Toplantı", 30), line(THURSDAY, "Metin", 45));
		mentoring(mert, LocalDate.parse(WEDNESDAY), 25);
		send(zeynep, get("/api/iskur/leader/weeks").param("weekStart", MONDAY.toString()), null)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.people[0].weekId").doesNotExist())
				.andExpect(jsonPath("$.people[0].days.missed").value(2))
				.andExpect(jsonPath("$.people[0].missedDays").value(Matchers.contains("2026-11-16", WEDNESDAY)))
				.andExpect(jsonPath("$.people[0].teamMinutes").value(0));
	}

	@Test
	void inBothTheDaysAreOnlyReadAndTheWeekIsApprovedOnce() throws Exception {
		runs(IskurReportFrequency.BOTH);
		save(mert, MONDAY, line(TUESDAY, "Afiş", 120), line(WEDNESDAY, "Video", 60));
		submitDay(mert, MONDAY, TUESDAY).andExpect(status().isOk())
				.andExpect(jsonPath("$.canSubmit").value(true))
				.andExpect(jsonPath("$.days[0].editable").value(true))
				.andExpect(jsonPath("$.approvedTotals").doesNotExist());
		assertThat(notificationsOf(zeynep)).isEmpty();

		// The leader reads the sent day as it is now; the other one stays the member's own.
		save(mert, MONDAY, line(TUESDAY, "Afiş v2", 100), line(WEDNESDAY, "Video", 60)).andExpect(status().isOk());
		UUID weekId = weekOf(mert).getId();
		leaderWeek(zeynep, weekId).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("DRAFT"))
				.andExpect(jsonPath("$.team[*].title").value(Matchers.contains("Afiş v2")))
				.andExpect(jsonPath("$.totals.teamMinutes").value(100))
				.andExpect(jsonPath("$.days[*].missed").value(Matchers.contains(false, true)))
				.andExpect(jsonPath("$.days[*].canDecide").value(Matchers.contains(false, false)))
				.andExpect(jsonPath("$.queue[0].weekId").value(weekId.toString()))
				.andExpect(jsonPath("$.queue[0].days.waiting").value(0));
		decideDays(zeynep, weekId, "APPROVE", null, TUESDAY).andExpect(status().isConflict());

		// Wednesday was missed, and the week goes all the same.
		submitWeek(mert, MONDAY).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUBMITTED"));
		submitDay(mert, MONDAY, WEDNESDAY).andExpect(status().isConflict());
		send(zeynep, post("/api/iskur/leader/weeks/{weekId}/decision", weekId), decision("APPROVE", null))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("APPROVED"))
				.andExpect(jsonPath("$.totals.teamMinutes").value(160))
				.andExpect(jsonPath("$.team.length()").value(2));
	}

	@Test
	void aDaySentStaysClosedToAnyoneWhoDoesNotReviewIt() throws Exception {
		runs(IskurReportFrequency.DAILY);
		save(mert, MONDAY, line(TUESDAY, "Afiş", 120));
		UUID weekId = weekOf(mert).getId();
		// Nothing sent yet: the draft is the member's own.
		leaderWeek(zeynep, weekId).andExpect(status().isNotFound());
		submitDay(mert, MONDAY, TUESDAY);
		leaderWeek(otherLeader, weekId).andExpect(status().isNotFound());
		decideDays(otherLeader, weekId, "APPROVE", null, TUESDAY).andExpect(status().isNotFound());
		decideDays(mert, weekId, "APPROVE", null, TUESDAY).andExpect(status().isForbidden());

		// The coordinator reads a member's day but the leader decides; a leader's own day is the coordinator's.
		coordinatorWeek(weekId).andExpect(status().isOk())
				.andExpect(jsonPath("$.days[0].canDecide").value(false));
		coordinatorDecides(weekId, TUESDAY).andExpect(status().isNotFound());
		save(zeynep, MONDAY, line(TUESDAY, "Plan", 60));
		submitDay(zeynep, MONDAY, TUESDAY).andExpect(status().isOk());
		UUID leaderWeekId = weekOf(zeynep).getId();
		assertThat(notificationsOf(coordinator)).singleElement().satisfies(notification -> assertThat(
				notification.getHref())
				.isEqualTo("/coordinator/programs/" + program.getId() + "/iskur/weeks/" + leaderWeekId));
		coordinatorDecides(leaderWeekId, TUESDAY).andExpect(status().isOk())
				.andExpect(jsonPath("$.days[0].status").value("APPROVED"));
	}

	@Test
	void theCoordinatorsTableAndHomeBoxReadADailyWeekFromItsDays() throws Exception {
		runs(IskurReportFrequency.DAILY);
		save(mert, MONDAY, line("2026-11-16", "Toplantı", 30), line(TUESDAY, "Afiş", 120),
				line(WEDNESDAY, "Video", 60));
		submitDay(mert, MONDAY, TUESDAY);
		submitDay(mert, MONDAY, WEDNESDAY);
		decideDays(zeynep, weekOf(mert).getId(), "APPROVE", null, WEDNESDAY);

		at(Instant.parse("2026-11-24T12:00:00Z"));
		send(coordinator, get("/api/coordinator/programs/{id}/iskur/weeks/tracking", program.getId()), null)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.rows[0].fullName").value("Mert Demir"))
				.andExpect(jsonPath("$.rows[0].lastWeek.state").value("WAITING"))
				.andExpect(jsonPath("$.rows[0].lastWeek.waitingDays").value(5))
				.andExpect(jsonPath("$.rows[0].lastWeek.decidedBy.fullName").value("Zeynep Kaya"))
				.andExpect(jsonPath("$.rows[0].lastWeek.days.sent").value(2))
				.andExpect(jsonPath("$.rows[0].lastWeek.days.waiting").value(1))
				.andExpect(jsonPath("$.rows[0].lastWeek.days.approved").value(1))
				.andExpect(jsonPath("$.rows[0].lastWeek.days.missed").value(1))
				// Nothing logged: nothing sent, and nothing missed.
				.andExpect(jsonPath("$.rows[1].lastWeek.state").value("NOT_SENT"))
				.andExpect(jsonPath("$.rows[1].lastWeek.days.missed").value(0));
		send(coordinator, get("/api/coordinator/iskur/weeks/summary"), null)
				.andExpect(jsonPath("$[0].notSentLastWeek").value(1))
				.andExpect(jsonPath("$[0].waitingLong").value(1));
		at(Instant.parse("2026-12-02T12:00:00Z"));
		send(coordinator, get("/api/coordinator/programs/{id}/iskur/weeks/tracking", program.getId()), null)
				.andExpect(jsonPath("$.olderWaiting[0].fullName").value("Mert Demir"));
	}

	@Test
	void inDailyTheRemindersNameTheUnsentDaysAndTheNudgeIsAboutTheLongestWait() throws Exception {
		runs(IskurReportFrequency.DAILY);
		save(mert, MONDAY, line("2026-11-16", "Toplantı", 30), line(TUESDAY, "Afiş", 120));
		mentoring(mert, LocalDate.parse(WEDNESDAY), 25);
		submitDay(mert, MONDAY, TUESDAY);
		notificationRepository.deleteAll();

		// Zeynep and Kaan logged nothing, so they owe nothing.
		assertThat(reminders.remindThisWeek()).isEqualTo(1);
		assertThat(reminders.remindThisWeek()).isZero();
		assertThat(notificationsOf(mert)).singleElement()
				.satisfies(notification -> assertThat(notification.getBody()).contains("16.11, 18.11"));

		assertThat(reminders.nudgeReviewers()).isZero();
		at(Instant.parse("2026-11-20T12:00:00Z"));
		submitDay(mert, MONDAY, "2026-11-16");
		notificationRepository.deleteAll();
		at(Instant.parse("2026-11-23T13:00:00Z"));
		assertThat(reminders.nudgeReviewers()).isEqualTo(1);
		assertThat(reminders.nudgeReviewers()).isZero();
		assertThat(notificationsOf(zeynep)).singleElement()
				.satisfies(notification -> assertThat(notification.getBody()).contains("Mert Demir", "4"));
		// Tuesday, the longest wait, is decided: Monday, sent before that nudge, gets its own.
		decideDays(zeynep, weekOf(mert).getId(), "APPROVE", null, TUESDAY);
		assertThat(reminders.nudgeReviewers()).isEqualTo(1);
	}

	@Test
	void aDecisionDoesNotSilenceTheReminderAboutAnotherDay() throws Exception {
		runs(IskurReportFrequency.DAILY);
		save(mert, MONDAY, line(TUESDAY, "Afiş", 120), line(WEDNESDAY, "Video", 60));
		submitDay(mert, MONDAY, TUESDAY);
		decideDays(zeynep, weekOf(mert).getId(), "APPROVE", null, TUESDAY).andExpect(status().isOk());
		assertThat(reminders.remindThisWeek()).isEqualTo(1);
	}

	@Test
	void aDaySentBackWhoseWorkMovedElsewhereCanStillBeClosed() throws Exception {
		runs(IskurReportFrequency.DAILY);
		save(mert, MONDAY, line(TUESDAY, "Afiş", 120));
		submitDay(mert, MONDAY, TUESDAY);
		UUID weekId = weekOf(mert).getId();
		decideDays(zeynep, weekId, "REVISION", "Çarşamba yapıldı", TUESDAY);
		save(mert, MONDAY, line(WEDNESDAY, "Afiş", 120)).andExpect(jsonPath("$.days[0].canSubmit").value(true));
		submitDay(mert, MONDAY, TUESDAY).andExpect(status().isOk());
		submitDay(mert, MONDAY, WEDNESDAY).andExpect(status().isOk());
		decideDays(zeynep, weekId, "APPROVE", null, TUESDAY, WEDNESDAY).andExpect(status().isOk())
				.andExpect(jsonPath("$.queue[0].status").value("APPROVED"))
				.andExpect(jsonPath("$.totals.teamMinutes").value(120));
	}

	@Test
	void inBothASentDayWaitsForNobody() throws Exception {
		runs(IskurReportFrequency.BOTH);
		save(mert, MONDAY, line(TUESDAY, "Afiş", 120));
		submitDay(mert, MONDAY, TUESDAY);
		at(Instant.parse("2026-11-24T12:00:00Z"));
		assertThat(reminders.nudgeReviewers()).isZero();
		// The week itself is still owed, by everyone placed.
		assertThat(reminders.remindLastWeek()).isEqualTo(3);
		send(coordinator, get("/api/coordinator/programs/{id}/iskur/weeks/tracking", program.getId()), null)
				.andExpect(jsonPath("$.rows[0].lastWeek.state").value("NOT_SENT"))
				.andExpect(jsonPath("$.rows[0].lastWeek.weekId").value(weekOf(mert).getId().toString()))
				.andExpect(jsonPath("$.rows[0].lastWeek.days.sent").value(1))
				.andExpect(jsonPath("$.rows[0].lastWeek.days.waiting").value(0));
	}

	private void at(Instant now) {
		doReturn(now).when(calendar).now();
	}

	/** The program has run this way since this week's Monday. */
	private void runs(IskurReportFrequency frequency) {
		IskurReportFrequencyChange change = new IskurReportFrequencyChange(program.getId(), MONDAY);
		change.choose(frequency, coordinator.getId(), NOW);
		frequencyRepository.saveAndFlush(change);
	}

	private IskurWorkWeek weekOf(AppUser intern) {
		return weekRepository.findByProgramIdAndUserIdAndWeekStart(program.getId(), intern.getId(), MONDAY)
				.orElseThrow();
	}

	private List<Notification> notificationsOf(AppUser user) {
		return notificationRepository.findByRecipientIdOrderByCreatedAtDesc(user.getId());
	}

	private ResultActions choose(AppUser actor, String frequency) throws Exception {
		return send(actor, put(FREQUENCY, program.getId()), "{\"frequency\":\"" + frequency + "\"}");
	}

	private ResultActions save(AppUser actor, LocalDate monday, String... lines) throws Exception {
		return send(actor, put("/api/iskur/week/{monday}/entries", monday),
				"{\"entries\":[" + String.join(",", lines) + "]}");
	}

	private static String line(String date, String title, int minutes) {
		return "{\"date\":\"%s\",\"kind\":\"TEAM\",\"title\":\"%s\",\"minutes\":%d}".formatted(date, title, minutes);
	}

	private ResultActions submitWeek(AppUser actor, LocalDate monday) throws Exception {
		return send(actor, post("/api/iskur/week/{monday}/submit", monday), "{}");
	}

	private ResultActions submitDay(AppUser actor, LocalDate monday, String date) throws Exception {
		return send(actor, post("/api/iskur/week/{monday}/days/{date}/submit", monday, date), "{}");
	}

	private ResultActions objectToDay(AppUser actor, String date) throws Exception {
		return send(actor, post("/api/iskur/week/{monday}/days/{date}/objection", MONDAY, date),
				"{\"objection\":\" Bağlantıyı paylaştım \"}");
	}

	private ResultActions leaderWeek(AppUser actor, UUID weekId) throws Exception {
		return send(actor, get("/api/iskur/leader/weeks/{weekId}", weekId), null);
	}

	private ResultActions coordinatorWeek(UUID weekId) throws Exception {
		return send(coordinator, get("/api/coordinator/programs/{id}/iskur/weeks/{weekId}", program.getId(), weekId),
				null);
	}

	private ResultActions coordinatorDecides(UUID weekId, String date) throws Exception {
		return send(coordinator, post("/api/coordinator/programs/{id}/iskur/weeks/{weekId}/days/decision",
				program.getId(), weekId), daysDecision("APPROVE", null, date));
	}

	private ResultActions decideDays(AppUser actor, UUID weekId, String decision, String reason, String... dates)
			throws Exception {
		return send(actor, post("/api/iskur/leader/weeks/{weekId}/days/decision", weekId),
				daysDecision(decision, reason, dates));
	}

	private static String daysDecision(String decision, String reason, String... dates) {
		return "{\"dates\":[\"" + String.join("\",\"", dates) + "\"]," + decision(decision, reason).substring(1);
	}

	private static String decision(String decision, String reason) {
		return ("{\"decision\":\"%s\",\"timeMatchesWork\":true,\"effortDocumented\":true,\"outputsSufficient\":true,"
				+ "\"reason\":%s}").formatted(decision, reason == null ? "null" : "\"" + reason + "\"");
	}

	private ResultActions send(AppUser actor, MockHttpServletRequestBuilder request, String body) throws Exception {
		MockHttpServletRequestBuilder signed = request.with(signedInAs(actor));
		return mockMvc
				.perform(body == null ? signed : signed.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private void mentoring(AppUser mentor, LocalDate date, int minutes) {
		PeerActivity activity = new PeerActivity();
		activity.setId(UUID.randomUUID());
		activity.setMentorId(mentor.getId());
		activity.setProgramId(program.getId());
		activity.setActivityDate(date);
		activity.setActivityType(PeerActivityType.MESSAGE_FOLLOW_UP);
		activity.setTitle("Mesajlaşma");
		activity.setDurationMinutes(minutes);
		activity.setCreatedAt(NOW);
		activityRepository.saveAndFlush(activity);
	}

	/** A student of the institution with the peer mentor badge. */
	private void becomePeerMentor(AppUser user) {
		InstitutionPerson person = new InstitutionPerson("odtu-test", "student-" + user.getId());
		person.setFullName(user.getFullName());
		person.setEmail(user.getEmail());
		person.setSource(InstitutionDataSource.IMPORT);
		person.setSyncedAt(NOW);
		person.setKinds(Set.of(IdentityKind.STUDENT));
		person.setUser(user);
		institutionPersonRepository.saveAndFlush(person);
		user.grant(UserRole.MENTOR, PermissionSource.BADGE, NOW.minus(Duration.ofDays(30)));
		userRepository.saveAndFlush(user);
	}

	private UUID activityOn(String date) {
		return activityRepository.findAll().stream()
				.filter(activity -> activity.getActivityDate().equals(LocalDate.parse(date)))
				.findFirst().orElseThrow().getId();
	}

	private static String activity(String date, int minutes) {
		return "{\"activityDate\":\"%s\",\"type\":\"EVENT\",\"title\":\"Etkinlik\",\"durationMinutes\":%d}"
				.formatted(date, minutes);
	}

	private ResultActions addActivity(AppUser actor, String date, int minutes) throws Exception {
		return send(actor, post("/api/peer-mentoring/reports/activities"), activity(date, minutes));
	}

	private ResultActions changeActivity(AppUser actor, UUID id, String date, int minutes) throws Exception {
		return send(actor, put("/api/peer-mentoring/reports/activities/{id}", id), activity(date, minutes));
	}

	private ResultActions removeActivity(AppUser actor, UUID id) throws Exception {
		return send(actor, delete("/api/peer-mentoring/reports/activities/{id}", id), null);
	}

	private ResultActions saveReport(AppUser actor, Meeting meeting, int minutes) throws Exception {
		return send(actor, put("/api/peer-mentoring/reports/meetings/{id}", meeting.getId()),
				"{\"actualDurationMinutes\":%d,\"followUpNeeded\":false}".formatted(minutes));
	}

	private ResultActions logSession(AppUser actor, Meeting meeting, String at, int minutes) throws Exception {
		return send(actor, post("/api/mentorship-requests/{id}/meetings", meeting.getMentorshipRequest().getId()),
				"{\"scheduledAt\":\"%s\",\"durationMinutes\":%d,\"status\":\"COMPLETED\"}".formatted(at, minutes));
	}

	private ResultActions createSession(AppUser actor, Meeting like, String at) throws Exception {
		return send(actor, post("/api/meetings"), """
				{"mentorId":"%s","mentorshipRequestId":"%s","scheduledAt":"%s","durationMinutes":30,
				"agenda":"CAREER_INTERNSHIP","status":"COMPLETED"}
				""".formatted(actor.getId(), like.getMentorshipRequest().getId(), at));
	}

	/** A held 30-minute peer session of {@code mentor} with another student. */
	private Meeting session(AppUser mentor, Instant at) {
		AppUser mentee = intern("Ece Ak");
		Organization team = new Organization();
		team.setName(mentee.getFullName());
		team = organizationRepository.saveAndFlush(team);
		mentee.setOrganization(team);
		userRepository.saveAndFlush(mentee);
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(mentee);
		request.setMentor(mentor);
		request.setOrganization(team);
		request.setProgram(program);
		request.setRequestedForName(mentee.getFullName());
		request.setSupportArea("CAREER_INTERNSHIP");
		request.setSummary("Staj başvurusu");
		request.setUrgency(MentorshipRequestUrgency.NOT_URGENT);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.IN_PERSON);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		request.setAcceptedAt(NOW.minus(Duration.ofDays(7)));
		request = mentorshipRequestRepository.saveAndFlush(request);
		Meeting meeting = new Meeting();
		meeting.setOrganization(team);
		meeting.setMentor(mentor);
		meeting.setMentorshipRequest(request);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(30);
		meeting.setStatus(MeetingStatus.COMPLETED);
		return meetingRepository.saveAndFlush(meeting);
	}

	private void place(AppUser who, IskurTeam into, IskurTeamRole role, AppUser leader) {
		IskurPlacement placement = new IskurPlacement(program.getId(), who.getId(), coordinator.getId(),
				Instant.parse("2026-11-10T09:00:00Z"));
		placement.setTeamId(into.getId());
		placement.setTeamRole(role);
		placement.setLeaderId(leader == null ? null : leader.getId());
		placement.setWeeklyDays((short) 2);
		placementRepository.saveAndFlush(placement);
	}

	/** Someone on the program's İŞKUR intern list, as the coordinator would add them. */
	private AppUser intern(String name) {
		AppUser user = user(name, UserRole.MENTEE);
		user.setProgramId(program.getId());
		internEmailRepository.saveAndFlush(new IskurInternEmail(program.getId(),
				user.getEmail().toLowerCase(Locale.ROOT), null, NOW));
		return userRepository.saveAndFlush(user);
	}

	private AppUser user(String name, UserRole role) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@example.test");
		user.setRole(role);
		return userRepository.saveAndFlush(user);
	}
}
