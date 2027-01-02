package com.dps.teknokent.integration;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.BadgeCode;
import com.dps.teknokent.domain.BadgeSource;
import com.dps.teknokent.domain.BadgeStatus;
import com.dps.teknokent.domain.IskurGroupTaskScope;
import com.dps.teknokent.domain.IskurReportFrequency;
import com.dps.teknokent.domain.IskurTaskKind;
import com.dps.teknokent.domain.IskurTeamRole;
import com.dps.teknokent.domain.IskurWeekStatus;
import com.dps.teknokent.domain.IskurWorkEntryKind;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurGroupTask;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurReportFrequencyChange;
import com.dps.teknokent.entity.IskurTask;
import com.dps.teknokent.entity.IskurTeam;
import com.dps.teknokent.entity.IskurUnit;
import com.dps.teknokent.entity.IskurWorkDay;
import com.dps.teknokent.entity.IskurWorkEntry;
import com.dps.teknokent.entity.IskurWorkWeek;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramAttendance;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramCoordinatorFeature;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.entity.UserBadge;
import com.dps.teknokent.service.PeerReportCalendar;

import jakarta.persistence.EntityManager;

/**
 * The management summary through the ODTÜ edition's security chain and H2. Today is Wednesday 17 March 2027, in a
 * spring semester that began on Monday 1 February; the fall semester before it is over. Selin created both and runs
 * the Medya unit in the spring; Burak runs the spring too, but no unit. Araştırma has no coordinator, so it is both's.
 */
@SpringBootTest(properties = "app.edition=ODTU")
@AutoConfigureMockMvc
@Transactional
class ManagementSummaryIntegrationTest {

	private static final String TOPIC = "CAREER_INTERNSHIP";
	private static final Instant NOW = Instant.parse("2027-03-17T09:00:00Z");

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private EntityManager entityManager;
	@MockitoSpyBean
	private PeerReportCalendar calendar;

	private AppUser admin;
	private AppUser coordinator;
	private AppUser unitCoordinator;
	private Program fall;
	private Program spring;
	private AppUser mentor;
	private AppUser ayse;
	private AppUser mert;
	private IskurTeam media;
	private IskurTeam research;

	@BeforeEach
	void setUp() {
		doReturn(NOW).when(calendar).now();
		admin = user("Admin Test", UserRole.ADMIN, null);
		coordinator = user("Selin Er", UserRole.COORDINATOR, null);
		unitCoordinator = user("Burak Tan", UserRole.COORDINATOR, null);
		fall = semester("Güz", "2026-09-14", "2027-01-15", ProgramStatus.COMPLETED);
		spring = semester("Bahar", "2027-02-01", "2027-06-30", ProgramStatus.ACTIVE);
		coordinates(unitCoordinator, spring);
		media = team("Medya", coordinator);
		research = team("Araştırma", null);
		mentor = user("Deniz Ak", UserRole.MENTEE, spring);
		ayse = user("Ayşe Yıldız", UserRole.MENTEE, spring);
		mert = user("Mert Demir", UserRole.MENTEE, spring);
	}

	@Test
	void countsSessionsMarkedAsHeldAndAGroupSessionOnceNextToTheSameDaysOfTheMonthBefore() throws Exception {
		MentorshipRequest withAyse = match(ayse, mentor, spring, TOPIC, "2027-02-02T09:00:00Z");
		MentorshipRequest withMert = match(mert, mentor, spring, TOPIC, "2027-03-02T09:00:00Z");
		MentorshipRequest noTopic = match(ayse, mert, spring, "Genel", "2027-03-02T09:00:00Z");
		held(withAyse, "2027-03-08T09:00:00Z", 60);
		held(withMert, "2027-03-08T09:00:00Z", 60);
		held(noTopic, "2027-03-09T09:00:00Z", 30);
		// The last minute of the day before the month, in Istanbul: February's 28th, so past the 17 compared days too.
		held(withAyse, "2027-02-28T20:59:00Z", 45);
		held(withAyse, "2027-02-17T20:30:00Z", 45);
		meeting(withAyse, "2027-03-10T09:00:00Z", 60);
		meeting(withAyse, "2027-03-17T08:45:00Z", 60);
		meeting(withAyse, "2027-03-20T09:00:00Z", 60);
		meeting(withAyse, "2027-03-11T09:00:00Z", 60).setNoShowAt(Instant.parse("2027-03-11T10:00:00Z"));
		meeting(withAyse, "2027-03-12T09:00:00Z", 60).setStatus(MeetingStatus.CANCELLED);

		march(coordinator)
				.andExpect(jsonPath("$.period.running").value(true))
				.andExpect(jsonPath("$.period.countedTo").value("2027-03-17"))
				.andExpect(jsonPath("$.period.peer.sessions.held").value(2))
				.andExpect(jsonPath("$.period.peer.sessions.heldMinutes").value(90))
				.andExpect(jsonPath("$.period.peer.sessions.notMarked").value(1))
				.andExpect(jsonPath("$.period.peer.sessions.noShow").value(1))
				.andExpect(jsonPath("$.period.peer.sessions.cancelled").value(1))
				.andExpect(jsonPath("$.period.peer.sessions.topics", hasSize(9)))
				.andExpect(jsonPath("$.period.peer.sessions.topics[?(@.category == '%s')].sessions", TOPIC)
						.value(contains(1)))
				.andExpect(jsonPath("$.period.peer.sessions.topics[8].category").value(nullValue()))
				.andExpect(jsonPath("$.period.peer.sessions.topics[8].sessions").value(1))
				.andExpect(jsonPath("$.period.peer.sessions.topics[8].minutes").value(30))
				.andExpect(jsonPath("$.period.peer.people.mentorsWithSession").value(2))
				.andExpect(jsonPath("$.period.peer.people.enrolledStudents").value(3))
				.andExpect(jsonPath("$.period.peer.people.activeStudents").value(3))
				.andExpect(jsonPath("$.period.peer.activeMatches").value(2))
				.andExpect(jsonPath("$.previous.from").value("2027-02-01"))
				.andExpect(jsonPath("$.previous.to").value("2027-02-17"))
				.andExpect(jsonPath("$.previous.peer.sessions.held").value(1))
				.andExpect(jsonPath("$.previous.peer.activeMatches").value(1))
				.andExpect(jsonPath("$.previous.peer.people.enrolledStudents").value(nullValue()))
				.andExpect(jsonPath("$.previous.peer.people.activeStudents").value(2));
	}

	@Test
	void aTeamsMeetingWithItsMentorIsNotPeerMentoringInTheTotalsOrTheDetailList() throws Exception {
		held(match(ayse, mentor, spring, TOPIC, "2027-03-02T09:00:00Z"), "2027-03-08T09:00:00Z", 60);
		// Booked from the calendar: no topic, but a student's own session.
		held(match(mert, mentor, spring, "Genel", "2027-03-02T09:00:00Z"), "2027-03-09T09:00:00Z", 30);
		AppUser teamMentor = user("Can Uz", UserRole.MENTOR, null);
		Meeting teamMeeting = teamMeeting(teamMentor, "2027-03-10T09:00:00Z", 45);
		rate(teamMeeting, ayse, 5);

		march(coordinator)
				.andExpect(jsonPath("$.period.peer.sessions.held").value(2))
				.andExpect(jsonPath("$.period.peer.sessions.heldMinutes").value(90))
				.andExpect(jsonPath("$.period.peer.sessions.topics[8].sessions").value(1))
				.andExpect(jsonPath("$.period.peer.people.mentorsWithSession").value(1))
				.andExpect(jsonPath("$.period.peer.rating.heldSessions").value(2))
				.andExpect(jsonPath("$.period.peer.rating.ratedSessions").value(0));
		assertThat(detailOf(coordinator).getFirst()).containsExactly(
				List.of("Mentor", "Konu", "Yapılan görüşme", "Dakika", "Saat"),
				List.of("Deniz Ak", "Kariyer ve Staj", "1", "60", "1"),
				List.of("Deniz Ak", "Konu yok", "1", "30", "0.5"));
	}

	@Test
	void aSessionInTopicsOfTwoCategoriesIsInOneOfThemSoTheTopicsAddUp() throws Exception {
		held(match(ayse, mentor, spring, TOPIC, "2027-03-02T09:00:00Z"), "2027-03-08T09:00:00Z", 60);
		held(match(mert, mentor, spring, "INTERNATIONAL", "2027-03-02T09:00:00Z"), "2027-03-08T09:00:00Z", 60);

		march(coordinator)
				.andExpect(jsonPath("$.period.peer.sessions.held").value(1))
				.andExpect(jsonPath("$.period.peer.sessions.topics[?(@.sessions > 0)].category")
						.value(contains(TOPIC)))
				.andExpect(jsonPath("$.period.peer.sessions.topics[?(@.sessions > 0)].minutes").value(contains(60)));
	}

	@Test
	void theAverageRatingWaitsForFiveRatedSessions() throws Exception {
		MentorshipRequest request = match(ayse, mentor, spring, TOPIC, "2027-03-01T09:00:00Z");
		List<Meeting> sessions = new ArrayList<>();
		for (int day = 1; day <= 6; day++) {
			sessions.add(held(request, "2027-03-0" + day + "T09:00:00Z", 30));
		}
		sessions.subList(0, 4).forEach(session -> rate(session, ayse, 4));
		// The mentor's own feedback is not a rating of the session.
		rate(sessions.get(4), mentor, 1);
		march(coordinator)
				.andExpect(jsonPath("$.period.peer.rating.average").value(nullValue()))
				.andExpect(jsonPath("$.period.peer.rating.ratedSessions").value(4))
				.andExpect(jsonPath("$.period.peer.rating.heldSessions").value(6));

		rate(sessions.get(4), ayse, 5);
		march(coordinator)
				.andExpect(jsonPath("$.period.peer.rating.average").value(4.2))
				.andExpect(jsonPath("$.period.peer.rating.ratedSessions").value(5));
	}

	@Test
	void aFinishedSemesterKeepsItsActiveStudentsAndIsWhatTheNextOneIsComparedWith() throws Exception {
		held(match(ayse, mentor, fall, TOPIC, "2026-09-20T09:00:00Z"), "2026-09-22T09:00:00Z", 60);
		checkIn(mert, fall, 1, "2026-09-15T09:00:00Z");
		// Past the 45 days the spring has had so far.
		held(match(mert, mentor, fall, TOPIC, "2026-11-20T09:00:00Z"), "2026-12-01T09:00:00Z", 60);

		summary(coordinator, fall, "2026-09-14", "2027-01-15")
				.andExpect(jsonPath("$.period.running").value(false))
				.andExpect(jsonPath("$.period.peer.people.activeStudents").value(3))
				.andExpect(jsonPath("$.period.peer.people.enrolledStudents").value(nullValue()))
				.andExpect(jsonPath("$.period.peer.sessions.held").value(2))
				.andExpect(jsonPath("$.period.peer.attendance.checkIns").value(1))
				.andExpect(jsonPath("$.period.peer.attendance.rate").value(nullValue()))
				.andExpect(jsonPath("$.previous").value(nullValue()));
		summary(coordinator, spring, "2027-02-01", "2027-06-30")
				.andExpect(jsonPath("$.previous.programId").value(fall.getId().toString()))
				.andExpect(jsonPath("$.previous.to").value("2026-10-28"))
				.andExpect(jsonPath("$.previous.peer.sessions.held").value(1));
		// Burak did not run the fall semester.
		summary(unitCoordinator, spring, "2027-02-01", "2027-06-30")
				.andExpect(jsonPath("$.period.peer.sessions.held").value(0))
				.andExpect(jsonPath("$.previous").value(nullValue()));
	}

	@Test
	void enrolledStudentsAreUnknownOnceTheNextSemesterIsLaunched() throws Exception {
		// The fall ended on 15 January and its students are in the spring already, in the month it ended in.
		doReturn(Instant.parse("2027-01-20T09:00:00Z")).when(calendar).now();
		held(match(ayse, mentor, fall, TOPIC, "2027-01-04T09:00:00Z"), "2027-01-05T09:00:00Z", 60);

		summary(coordinator, fall, "2027-01-01", "2027-01-31")
				.andExpect(jsonPath("$.period.running").value(true))
				.andExpect(jsonPath("$.period.peer.people.activeStudents").value(2))
				.andExpect(jsonPath("$.period.peer.people.enrolledStudents").value(nullValue()));
	}

	@Test
	void attendanceCountsTheProgramWeeksThatBeganInThePeriodAndAreOver() throws Exception {
		for (AppUser student : List.of(mentor, ayse, mert)) {
			personalTeam(student);
		}
		// Weeks 5 and 6 are over; week 7 runs. Week 4 began in February.
		checkIn(ayse, spring, 4, "2027-02-23T09:00:00Z");
		checkIn(ayse, spring, 5, "2027-03-02T09:00:00Z");
		checkIn(mert, spring, 5, "2027-03-02T09:00:00Z");
		checkIn(ayse, spring, 6, "2027-03-09T09:00:00Z");
		checkIn(mentor, spring, 7, "2027-03-16T09:00:00Z");

		march(coordinator)
				.andExpect(jsonPath("$.period.peer.attendance.checkIns").value(3))
				.andExpect(jsonPath("$.period.peer.attendance.expected").value(6))
				.andExpect(jsonPath("$.period.peer.attendance.rate").value(50))
				.andExpect(jsonPath("$.period.peer.people.activeStudents").value(3));
	}

	@Test
	void aPeerMentorsBadgeIsNewOnlyTheFirstTime() throws Exception {
		badge(mentor, BadgeCode.PEER_MENTOR, fall, "2026-10-01T09:00:00Z");
		badge(mentor, BadgeCode.PEER_MENTOR, spring, "2027-03-01T09:00:00Z");
		badge(ayse, BadgeCode.PEER_MENTOR, spring, "2027-03-05T09:00:00Z");
		UserBadge ended = badge(mert, BadgeCode.PEER_MENTOR, spring, "2027-02-05T09:00:00Z");
		ended.setStatus(BadgeStatus.REVOKED);
		ended.setRevokedAt(Instant.parse("2027-03-01T09:00:00Z"));
		held(match(ayse, mentor, spring, TOPIC, "2027-03-02T09:00:00Z"), "2027-03-08T09:00:00Z", 60);
		badge(mentor, BadgeCode.FIRST_SESSION, null, "2027-03-08T10:00:00Z");
		// Mert did nothing in the program this month.
		badge(mert, BadgeCode.FIRST_SESSION, null, "2027-03-08T10:00:00Z");

		march(coordinator)
				.andExpect(jsonPath("$.period.peer.people.peerMentors").value(2))
				.andExpect(jsonPath("$.period.peer.people.newPeerMentors").value(1))
				.andExpect(jsonPath("$.period.peer.people.badgesEarned").value(1))
				.andExpect(jsonPath("$.previous.peer.people.peerMentors").value(1))
				.andExpect(jsonPath("$.previous.peer.people.newPeerMentors").value(1));
	}

	@Test
	void iskurHoursAndLogsStopAtTheLastFinishedWeek() throws Exception {
		place(ayse, media, (short) 2, "2027-02-10T09:00:00Z");
		place(mert, research, null, "2027-02-10T09:00:00Z");
		log(ayse, "2027-03-01", IskurWeekStatus.APPROVED, 600);
		log(ayse, "2027-03-08", IskurWeekStatus.SUBMITTED, 300);
		log(mert, "2027-03-01", IskurWeekStatus.REJECTED, 120);
		log(mert, "2027-03-08", IskurWeekStatus.DRAFT, 60);
		log(ayse, "2027-03-15", IskurWeekStatus.SUBMITTED, 90);

		// Two work days: 660 minutes of team work a week, for two finished weeks.
		march(coordinator, admin)
				.andExpect(jsonPath("$.period.iskurAccess").value("AVAILABLE"))
				.andExpect(jsonPath("$.period.iskur.hours.countedTo").value("2027-03-14"))
				.andExpect(jsonPath("$.period.iskur.hours.minutes").value(900))
				.andExpect(jsonPath("$.period.iskur.hours.targetMinutes").value(1320))
				.andExpect(jsonPath("$.period.iskur.hours.studentsWithoutWorkDays").value(1))
				.andExpect(jsonPath("$.period.iskur.logs.expected").value(4))
				.andExpect(jsonPath("$.period.iskur.logs.sent").value(3))
				.andExpect(jsonPath("$.period.iskur.logs.approved").value(1))
				// Placed in the week of 8 February: one of the two finished weeks of 1–17 February.
				.andExpect(jsonPath("$.previous.iskur.hours.countedTo").value("2027-02-14"))
				.andExpect(jsonPath("$.previous.iskur.hours.targetMinutes").value(660))
				.andExpect(jsonPath("$.previous.iskur.logs.expected").value(2));
	}

	@Test
	void aDailyProgramCountsItsApprovedDaysAndHasNoWeeklyLogs() throws Exception {
		place(ayse, media, (short) 2, "2027-02-10T09:00:00Z");
		reportsFrom("2027-03-08", IskurReportFrequency.DAILY);
		log(ayse, "2027-03-01", IskurWeekStatus.APPROVED, 600);
		IskurWorkWeek daily = log(ayse, "2027-03-08", IskurWeekStatus.DRAFT, 300);
		day(daily, "2027-03-08", IskurWeekStatus.APPROVED);
		line(daily, "2027-03-09", IskurWorkEntryKind.TEAM, 120, 2);
		day(daily, "2027-03-09", IskurWeekStatus.SUBMITTED);
		line(daily, "2027-03-10", IskurWorkEntryKind.TEAM, 60, 3);
		line(daily, "2027-03-11", IskurWorkEntryKind.TEAM, 40, 4);
		day(daily, "2027-03-11", IskurWeekStatus.APPROVED);
		// Mert only wrote his day down: Ayşe's approved day of the same date says nothing about it.
		log(mert, "2027-03-08", IskurWeekStatus.DRAFT, 70);
		// This week is not over, so its approved day waits like a weekly log does.
		day(log(ayse, "2027-03-15", IskurWeekStatus.DRAFT, 90), "2027-03-15", IskurWeekStatus.APPROVED);

		march(coordinator)
				.andExpect(jsonPath("$.period.iskur.hours.countedTo").value("2027-03-14"))
				.andExpect(jsonPath("$.period.iskur.hours.minutes").value(940))
				.andExpect(jsonPath("$.period.iskur.hours.targetMinutes").value(1320))
				// Only the week before the change was sent as a week.
				.andExpect(jsonPath("$.period.iskur.logs.expected").value(1))
				.andExpect(jsonPath("$.period.iskur.logs.sent").value(1));
		summary(coordinator, spring, "2027-03-08", "2027-03-14")
				.andExpect(jsonPath("$.period.iskur.hours.minutes").value(340))
				.andExpect(jsonPath("$.period.iskur.logs").value(nullValue()))
				.andExpect(jsonPath("$.period.peer.people.activeStudents").value(1));
	}

	@Test
	void aDaySentForReadingCountsOnlyOnceItsWeekIsSent() throws Exception {
		place(ayse, media, (short) 2, "2027-02-10T09:00:00Z");
		reportsFrom("2027-03-01", IskurReportFrequency.BOTH);
		day(log(ayse, "2027-03-01", IskurWeekStatus.SUBMITTED, 600), "2027-03-01", IskurWeekStatus.SUBMITTED);
		day(log(ayse, "2027-03-08", IskurWeekStatus.DRAFT, 300), "2027-03-08", IskurWeekStatus.SUBMITTED);

		march(coordinator)
				.andExpect(jsonPath("$.period.iskur.hours.minutes").value(600))
				.andExpect(jsonPath("$.period.iskur.logs.expected").value(2))
				.andExpect(jsonPath("$.period.iskur.logs.sent").value(1));
	}

	@Test
	void weeklyNumbersOfARunningMonthAreComparedWithAsManyFinishedWeeks() throws Exception {
		// 1 February is a Monday and 1 January a Friday: the first 17 days hold two finished weeks and only one.
		doReturn(Instant.parse("2027-02-17T09:00:00Z")).when(calendar).now();
		spring.setStartDate(LocalDate.of(2027, 1, 4));
		place(ayse, media, (short) 2, "2027-01-04T09:00:00Z");
		for (String monday : List.of("2027-01-04", "2027-01-11", "2027-02-01", "2027-02-08")) {
			log(ayse, monday, IskurWeekStatus.APPROVED, 600);
		}
		for (AppUser student : List.of(mentor, ayse, mert)) {
			personalTeam(student);
		}

		ResultActions february = summary(coordinator, spring, "2027-02-01", "2027-02-28")
				.andExpect(jsonPath("$.previous.to").value("2027-01-17"));
		for (String side : List.of("period", "previous")) {
			february.andExpect(jsonPath("$.%s.iskur.hours.minutes", side).value(1200))
					.andExpect(jsonPath("$.%s.iskur.hours.targetMinutes", side).value(1320))
					.andExpect(jsonPath("$.%s.iskur.logs.expected", side).value(2))
					.andExpect(jsonPath("$.%s.iskur.logs.approved", side).value(2))
					.andExpect(jsonPath("$.%s.peer.attendance.expected", side).value(6));
		}
	}

	@Test
	void theIskurTargetEndsWithTheProgram() throws Exception {
		doReturn(Instant.parse("2027-04-20T09:00:00Z")).when(calendar).now();
		spring.setEndDate(LocalDate.of(2027, 3, 10));
		place(ayse, media, (short) 2, "2027-02-10T09:00:00Z");

		// 1 to 10 March has eight weekdays: 660 / 5 × 8. The weeks from 1 and 8 March were due, later ones not.
		march(coordinator)
				.andExpect(jsonPath("$.period.iskur.hours.countedTo").value("2027-03-31"))
				.andExpect(jsonPath("$.period.iskur.hours.targetMinutes").value(1056))
				.andExpect(jsonPath("$.period.iskur.logs.expected").value(2));
	}

	@Test
	void aTaskMadeFromACoordinatorsTaskCountsOnce() throws Exception {
		IskurGroupTask groupTask = new IskurGroupTask(spring.getId(), IskurGroupTaskScope.TEAM, media.getUnitId(),
				media.getId(), LocalDate.of(2027, 3, 1), coordinator.getId(), NOW);
		groupTask.setTitle("Tanıtım haftası");
		groupTask.setKind(IskurTaskKind.TEAM_TASK);
		entityManager.persist(groupTask);
		IskurTask fromGroup = task(media, ayse, "2027-03-02T09:00:00Z", "2027-03-05");
		fromGroup.setGroupTaskId(groupTask.getId());
		fromGroup.complete(Instant.parse("2027-03-04T09:00:00Z"));
		task(media, ayse, "2027-02-03T09:00:00Z", "2027-02-10");
		task(media, ayse, "2027-03-03T09:00:00Z", "2027-03-17");
		task(media, ayse, "2027-03-03T09:00:00Z", "2027-03-05").handOver("Sınav haftası", NOW);

		march(coordinator)
				.andExpect(jsonPath("$.period.iskur.tasks[*].team").value(contains("Medya", "Araştırma")))
				.andExpect(jsonPath("$.period.iskur.tasks[*].done").value(contains(1, 0)))
				.andExpect(jsonPath("$.period.iskur.tasks[*].open").value(contains(2, 0)))
				.andExpect(jsonPath("$.period.iskur.tasks[*].overdue").value(contains(1, 0)))
				.andExpect(jsonPath("$.previous.iskur.tasks[*].open").value(contains(1, 0)));
	}

	@Test
	void whoeverRunsOnlySomeUnitsGetsNoIskurNumbersButTheSameActiveStudents() throws Exception {
		place(ayse, media, (short) 2, "2027-02-10T09:00:00Z");
		log(ayse, "2027-03-01", IskurWeekStatus.APPROVED, 600);

		march(coordinator).andExpect(jsonPath("$.period.peer.people.activeStudents").value(1));
		march(unitCoordinator)
				.andExpect(jsonPath("$.period.iskurAccess").value("NOT_AVAILABLE_TO_YOU"))
				.andExpect(jsonPath("$.period.iskur").value(nullValue()))
				.andExpect(jsonPath("$.previous.iskur").value(nullValue()))
				.andExpect(jsonPath("$.period.peer.people.activeStudents").value(1));

		entityManager.find(Program.class, spring.getId()).setFeatures(EnumSet.of(ProgramFeature.PEER_MENTORING));
		march(admin).andExpect(jsonPath("$.period.iskurAccess").value("NOT_IN_PROGRAM"));
	}

	@Test
	void anEmptyMonthIsZeroInsideTheProgramAndUnknownOutsideIt() throws Exception {
		summary(coordinator, spring, "2027-02-01", "2027-02-28")
				.andExpect(jsonPath("$.period.peer.sessions.held").value(0))
				.andExpect(jsonPath("$.period.peer.people.activeStudents").value(0))
				.andExpect(jsonPath("$.period.peer.rating.average").value(nullValue()))
				.andExpect(jsonPath("$.period.iskur.hours.minutes").value(0))
				.andExpect(jsonPath("$.period.iskur.hours.targetMinutes").value(nullValue()))
				.andExpect(jsonPath("$.period.iskur.logs").value(nullValue()))
				.andExpect(jsonPath("$.previous").value(nullValue()));
		summary(coordinator, spring, "2027-01-01", "2027-01-31")
				.andExpect(jsonPath("$.period.peer").value(nullValue()))
				.andExpect(jsonPath("$.period.iskur").value(nullValue()));
		summary(coordinator, spring, "2027-04-01", "2027-04-30")
				.andExpect(jsonPath("$.period.countedTo").value(nullValue()))
				.andExpect(jsonPath("$.period.peer").value(nullValue()))
				.andExpect(jsonPath("$.previous").value(nullValue()));
	}

	@Test
	void namesNobodyAndIsForTheProgramsCoordinatorsAndAdminsOnly() throws Exception {
		held(match(ayse, mentor, spring, TOPIC, "2027-03-02T09:00:00Z"), "2027-03-08T09:00:00Z", 60);
		place(mert, media, (short) 2, "2027-02-10T09:00:00Z");
		task(media, mert, "2027-03-03T09:00:00Z", "2027-03-05");
		String body = march(admin).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
		for (AppUser person : List.of(admin, coordinator, unitCoordinator, mentor, ayse, mert)) {
			assertThat(body).doesNotContain(person.getFullName(), person.getEmail(), person.getId().toString());
		}

		request(unitCoordinator, fall, "2026-10-01", "2026-10-31").andExpect(status().isForbidden());
		request(ayse, spring, "2027-03-01", "2027-03-31").andExpect(status().isForbidden());
		request(coordinator, spring, "2027-03-31", "2027-03-01").andExpect(status().isBadRequest());
		request(coordinator, spring, "2027-03-01", "2028-03-02").andExpect(status().isBadRequest());
		request(coordinator, spring, "+999999999-12-01", "+999999999-12-31").andExpect(status().isBadRequest());
	}

	private ResultActions march(AppUser actor) throws Exception {
		return summary(actor, spring, "2027-03-01", "2027-03-31");
	}

	/** Both readers get the same numbers; returns the second one's. */
	private ResultActions march(AppUser actor, AppUser sameForThem) throws Exception {
		String first = march(actor).andReturn().getResponse().getContentAsString();
		ResultActions second = march(sameForThem);
		assertThat(second.andReturn().getResponse().getContentAsString()).isEqualTo(first);
		return second;
	}

	@Test
	void theDetailListNamesMentorsAndStudentsAndAddsUpToTheSummary() throws Exception {
		MentorshipRequest career = match(ayse, mentor, spring, TOPIC, "2027-03-02T09:00:00Z");
		held(career, "2027-03-08T09:00:00Z", 60);
		held(career, "2027-03-09T09:00:00Z", 45);
		held(match(mert, mentor, spring, "CAMPUS_LIFE", "2027-03-02T09:00:00Z"), "2027-03-10T09:00:00Z", 30);
		meeting(career, "2027-03-11T09:00:00Z", 60);
		IskurTask done = task(media, mert, "2027-03-02T09:00:00Z", "2027-03-05");
		done.setActualMinutes(90);
		done.complete(Instant.parse("2027-03-04T22:30:00Z"));
		task(media, ayse, "2027-03-02T09:00:00Z", "2027-03-05");
		task(research, ayse, "2027-03-03T09:00:00Z", "2027-03-25");
		task(media, ayse, "2027-03-03T09:00:00Z", "2027-03-05").handOver("Sınav haftası", NOW);

		march(coordinator)
				.andExpect(jsonPath("$.period.peer.sessions.held").value(3))
				.andExpect(jsonPath("$.period.peer.sessions.heldMinutes").value(135))
				.andExpect(jsonPath("$.period.iskur.tasks[*].done").value(contains(1, 0)))
				.andExpect(jsonPath("$.period.iskur.tasks[*].open").value(contains(1, 1)))
				.andExpect(jsonPath("$.period.iskur.tasks[*].overdue").value(contains(1, 0)));
		List<List<List<String>>> sheets = detailOf(coordinator);

		assertThat(sheets).hasSize(2);
		assertThat(sheets.getFirst()).containsExactly(
				List.of("Mentor", "Konu", "Yapılan görüşme", "Dakika", "Saat"),
				List.of("Deniz Ak", "Kariyer ve Staj", "2", "105", "1.75"),
				List.of("Deniz Ak", "Üniversite ve Kampüs Yaşamı", "1", "30", "0.5"));
		// 22:30 UTC is the next day in Istanbul.
		assertThat(sheets.getLast()).containsExactly(
				List.of("Öğrenci", "Ekip", "Görev", "Tür", "Son tarih", "Durum", "Tamamlanma tarihi", "Saat"),
				List.of("Ayşe Yıldız", "Medya", "Afiş", "Ekip görevi", "05.03.2027", "Gecikti", "", ""),
				List.of("Ayşe Yıldız", "Araştırma", "Afiş", "Ekip görevi", "25.03.2027", "Açık", "", ""),
				List.of("Mert Demir", "Medya", "Afiş", "Ekip görevi", "05.03.2027", "Tamamlandı", "05.03.2027", "1.5"));
	}

	@Test
	void theDetailListLeavesOutEverythingPrivate() throws Exception {
		MentorshipRequest request = match(ayse, mentor, spring, TOPIC, "2027-03-02T09:00:00Z");
		request.setRequesterMessage("OZEL-MESAJ");
		rate(held(request, "2027-03-08T09:00:00Z", 60), ayse, 2);
		IskurTask done = task(media, mert, "2027-03-02T09:00:00Z", "2027-03-05");
		done.setDescription("OZEL-ACIKLAMA");
		done.setOutputNote("OZEL-NOT");
		done.setOutputLink("https://ozel.example/cikti");
		done.complete(Instant.parse("2027-03-04T09:00:00Z"));
		done.setHandoverReason("OZEL-GEREKCE");

		String all = detailOf(admin).toString();

		assertThat(all).contains("Deniz Ak", "Mert Demir")
				.doesNotContain("OZEL", "ozel.example", "@summary.test", "Staj başvurusu", ayse.getFullName());
	}

	@Test
	void whoeverRunsSomeUnitsGetsTheirTeamsTasksAndIsToldSo() throws Exception {
		task(media, ayse, "2027-03-02T09:00:00Z", "2027-03-25");
		task(research, mert, "2027-03-02T09:00:00Z", "2027-03-25");

		List<List<String>> tasks = detailOf(unitCoordinator).getLast();

		assertThat(tasks.getFirst()).singleElement().asString().contains("yalnız sizin sorumlu olduğunuz ekipler");
		assertThat(tasks.toString()).contains("Mert Demir", "Araştırma").doesNotContain("Ayşe Yıldız", "Medya");
	}

	@Test
	void withoutIskurTheDetailListHasNoTaskSheet() throws Exception {
		task(media, ayse, "2027-03-02T09:00:00Z", "2027-03-25");
		AppUser peerOnly = user("Ece Akın", UserRole.COORDINATOR, null);
		coordinates(peerOnly, spring, ProgramFeature.PEER_MENTORING);

		assertThat(detailOf(peerOnly)).hasSize(1);
		entityManager.find(Program.class, spring.getId()).setFeatures(EnumSet.of(ProgramFeature.PEER_MENTORING));
		assertThat(detailOf(admin)).hasSize(1);
	}

	@Test
	void aTaskFinishedAfterThePeriodIsOpenInItAndAPeriodOutsideTheProgramIsEmpty() throws Exception {
		IskurTask later = task(media, ayse, "2027-02-10T09:00:00Z", "2027-02-20");
		later.setActualMinutes(60);
		later.complete(Instant.parse("2027-03-04T09:00:00Z"));

		assertThat(sheetsOf(detail(coordinator, spring, "2027-02-01", "2027-02-28")).getLast().getLast())
				.containsExactly("Ayşe Yıldız", "Medya", "Afiş", "Ekip görevi", "20.02.2027", "Gecikti", "", "");
		assertThat(sheetsOf(detail(coordinator, spring, "2026-12-01", "2026-12-31")))
				.allSatisfy(sheet -> assertThat(sheet).hasSize(1));
	}

	@Test
	void theDetailListIsForTheSameReadersAsTheSummary() throws Exception {
		detail(unitCoordinator, fall, "2026-10-01", "2026-10-31").andExpect(status().isForbidden());
		detail(ayse, spring, "2027-03-01", "2027-03-31").andExpect(status().isForbidden());
		detail(coordinator, spring, "2027-03-31", "2027-03-01").andExpect(status().isBadRequest());
	}

	private List<List<List<String>>> detailOf(AppUser actor) throws Exception {
		return sheetsOf(detail(actor, spring, "2027-03-01", "2027-03-31"));
	}

	private ResultActions detail(AppUser actor, Program program, String from, String to) throws Exception {
		entityManager.flush();
		entityManager.clear();
		return mockMvc.perform(get("/api/coordinator/programs/{id}/management-detail/export", program.getId())
				.param("from", from).param("to", to).with(signedInAs(actor)));
	}

	/** The file's sheets, as rows of cell texts. */
	private static List<List<List<String>>> sheetsOf(ResultActions file) throws Exception {
		byte[] body = file.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
		List<List<List<String>>> sheets = new ArrayList<>();
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(body), StandardCharsets.UTF_8)) {
			for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				if (entry.getName().startsWith("xl/worksheets/")) {
					sheets.add(rowsOf(new String(zip.readAllBytes(), StandardCharsets.UTF_8)));
				}
			}
		}
		return sheets;
	}

	private static List<List<String>> rowsOf(String sheet) {
		return Pattern.compile("<row>(.*?)</row>").matcher(sheet).results()
				.map(row -> Pattern.compile("<(?:v|t)>(.*?)</(?:v|t)>").matcher(row.group(1)).results()
						.map(cell -> cell.group(1))
						.toList())
				.toList();
	}

	private ResultActions summary(AppUser actor, Program program, String from, String to) throws Exception {
		return request(actor, program, from, to).andExpect(status().isOk());
	}

	private ResultActions request(AppUser actor, Program program, String from, String to) throws Exception {
		entityManager.flush();
		entityManager.clear();
		return mockMvc.perform(get("/api/coordinator/programs/{id}/management-summary", program.getId())
				.param("from", from).param("to", to).with(signedInAs(actor)));
	}

	private MentorshipRequest match(AppUser mentee, AppUser peerMentor, Program program, String topic,
			String acceptedAt) {
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(mentee);
		request.setMentor(peerMentor);
		request.setOrganization(personalTeam(mentee));
		request.setProgram(program);
		request.setRequestedForName("Kendisi");
		request.setSupportArea(topic);
		request.setSummary("Staj başvurusu");
		request.setUrgency(MentorshipRequestUrgency.NOT_URGENT);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.IN_PERSON);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		request.setAcceptedAt(Instant.parse(acceptedAt));
		entityManager.persist(request);
		entityManager.flush();
		// Hibernate stamps the real clock, and never writes the column again.
		entityManager.createNativeQuery("update mentorship_request set created_at = :at where id = :id")
				.setParameter("at", Instant.parse(acceptedAt)).setParameter("id", request.getId()).executeUpdate();
		return request;
	}

	private Organization personalTeam(AppUser student) {
		Organization team = student.getOrganization();
		if (team == null) {
			team = new Organization();
			team.setName(student.getFullName());
			team.setPersonal(true);
			entityManager.persist(team);
			student.setOrganization(team);
			entityManager.merge(student);
		}
		return team;
	}

	/** A held meeting of a real team of the spring semester, with no request behind it. */
	private Meeting teamMeeting(AppUser teamMentor, String at, int minutes) {
		Organization team = new Organization();
		team.setName("Orbit");
		entityManager.persist(team);
		ProgramStartup membership = new ProgramStartup();
		membership.setId(UUID.randomUUID());
		membership.setProgramId(spring.getId());
		membership.setOrganizationId(team.getId());
		membership.setCreatedAt(NOW);
		entityManager.persist(membership);
		Meeting meeting = new Meeting();
		meeting.setOrganization(team);
		meeting.setMentor(teamMentor);
		meeting.setScheduledAt(Instant.parse(at));
		meeting.setDurationMinutes(minutes);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		meeting.setHeldConfirmedAt(Instant.parse(at).plus(Duration.ofHours(1)));
		entityManager.persist(meeting);
		return meeting;
	}

	private Meeting held(MentorshipRequest request, String at, int minutes) {
		Meeting meeting = meeting(request, at, minutes);
		meeting.setHeldConfirmedAt(Instant.parse(at).plus(Duration.ofHours(1)));
		return meeting;
	}

	private Meeting meeting(MentorshipRequest request, String at, int minutes) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(request.getOrganization());
		meeting.setMentor(request.getMentor());
		meeting.setMentorshipRequest(request);
		meeting.setScheduledAt(Instant.parse(at));
		meeting.setDurationMinutes(minutes);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		entityManager.persist(meeting);
		return meeting;
	}

	private void rate(Meeting meeting, AppUser author, int score) {
		MeetingFeedback feedback = new MeetingFeedback();
		feedback.setMeeting(entityManager.getReference(Meeting.class, meeting.getId()));
		feedback.setAuthor(entityManager.getReference(AppUser.class, author.getId()));
		feedback.setCreatedAt(NOW);
		feedback.setRatings(new ArrayList<>(List.of(score, score)));
		entityManager.persist(feedback);
	}

	private void checkIn(AppUser student, Program program, int week, String at) {
		ProgramAttendance row = new ProgramAttendance();
		row.setId(UUID.randomUUID());
		row.setProgramId(program.getId());
		row.setUserId(student.getId());
		row.setWeekNumber(week);
		row.setCheckedInAt(Instant.parse(at));
		entityManager.persist(row);
	}

	private UserBadge badge(AppUser holder, BadgeCode code, @Nullable Program program, String at) {
		UserBadge award = new UserBadge();
		award.setId(UUID.randomUUID());
		award.setUserId(holder.getId());
		award.setBadgeCode(code);
		award.setProgramId(program == null ? null : program.getId());
		award.setStatus(BadgeStatus.ACTIVE);
		award.setSource(BadgeSource.RULE);
		award.setAwardedAt(Instant.parse(at));
		entityManager.persist(award);
		return award;
	}

	private void place(AppUser who, IskurTeam team, @Nullable Short weeklyDays, String at) {
		IskurPlacement placement = new IskurPlacement(spring.getId(), who.getId(), coordinator.getId(),
				Instant.parse(at));
		placement.setTeamId(team.getId());
		placement.setTeamRole(IskurTeamRole.MEMBER);
		placement.setWeeklyDays(weeklyDays);
		entityManager.persist(placement);
	}

	private IskurWorkWeek log(AppUser student, String monday, IskurWeekStatus status, int teamMinutes) {
		IskurWorkWeek week = new IskurWorkWeek(spring.getId(), student.getId(), LocalDate.parse(monday), NOW);
		week.setStatus(status);
		entityManager.persist(week);
		line(week, monday, IskurWorkEntryKind.TEAM, teamMinutes, 0);
		// Support work is not team work.
		line(week, monday, IskurWorkEntryKind.SUPPORT_ACTIVITY, 45, 1);
		return week;
	}

	private void day(IskurWorkWeek week, String date, IskurWeekStatus status) {
		IskurWorkDay day = new IskurWorkDay(week.getId(), LocalDate.parse(date), NOW);
		day.submit(NOW);
		day.setStatus(status);
		entityManager.persist(day);
	}

	private void reportsFrom(String monday, IskurReportFrequency frequency) {
		IskurReportFrequencyChange change = new IskurReportFrequencyChange(spring.getId(), LocalDate.parse(monday));
		change.choose(frequency, coordinator.getId(), NOW);
		entityManager.persist(change);
	}

	private void line(IskurWorkWeek week, String date, IskurWorkEntryKind kind, int minutes, int order) {
		IskurWorkEntry line = new IskurWorkEntry(week.getId(), kind, order, NOW);
		line.setEntryDate(LocalDate.parse(date));
		line.setTitle("Afiş tasarımı");
		line.setMinutes(minutes);
		entityManager.persist(line);
	}

	private IskurTask task(IskurTeam team, AppUser assignee, String createdAt, String dueDate) {
		IskurTask task = new IskurTask(spring.getId(), team.getId(), assignee.getId(), coordinator.getId(),
				Instant.parse(createdAt));
		task.setTitle("Afiş");
		task.setKind(IskurTaskKind.TEAM_TASK);
		task.setEstimatedMinutes(60);
		task.setDueDate(LocalDate.parse(dueDate));
		entityManager.persist(task);
		return task;
	}

	private IskurTeam team(String name, @Nullable AppUser runBy) {
		IskurUnit unit = new IskurUnit(spring.getId(), name, 0, admin.getId(), NOW);
		unit.setCoordinatorId(runBy == null ? null : runBy.getId());
		entityManager.persist(unit);
		IskurTeam team = new IskurTeam(unit, name, "Medya".equals(name) ? 0 : 1, NOW);
		entityManager.persist(team);
		return team;
	}

	private AppUser user(String name, UserRole role, @Nullable Program program) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@summary.test");
		user.setRole(role);
		user.setProgramId(program == null ? null : program.getId());
		entityManager.persist(user);
		return user;
	}

	/** Created by Selin, who so runs all of its features and, in the spring, a unit. */
	private Program semester(String name, String start, String end, ProgramStatus status) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName(name);
		created.setProgramType(ProgramType.SEMESTER);
		created.setFeatures(EnumSet.of(ProgramFeature.PEER_MENTORING, ProgramFeature.ISKUR));
		created.setCreatedBy(coordinator.getId());
		created.setCreatedAt(NOW);
		created.setStatus(status);
		created.setStartDate(LocalDate.parse(start));
		created.setEndDate(LocalDate.parse(end));
		entityManager.persist(created);
		return created;
	}

	private void coordinates(AppUser user, Program program) {
		coordinates(user, program, program.features().toArray(ProgramFeature[]::new));
	}

	private void coordinates(AppUser user, Program program, ProgramFeature... features) {
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(program.getId());
		link.setUserId(user.getId());
		link.setAddedBy(admin.getId());
		link.setCreatedAt(NOW);
		entityManager.persist(link);
		for (ProgramFeature feature : features) {
			entityManager.persist(new ProgramCoordinatorFeature(program.getId(), user.getId(), feature));
		}
	}
}
