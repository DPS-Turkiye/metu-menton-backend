package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.CoordinatorAgendaKind;
import com.dps.teknokent.domain.IskurTaskStatus;
import com.dps.teknokent.domain.IskurTeamChangeStatus;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.PeerReportStatus;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.dto.responses.CoordinatorOverviewResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.PeerMeetingReport;
import com.dps.teknokent.entity.PeerWeeklyReport;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurTaskRepository;
import com.dps.teknokent.repository.IskurTeamChangeRequestRepository;
import com.dps.teknokent.repository.IskurWorkDayRepository;
import com.dps.teknokent.repository.IskurWorkWeekRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.PeerMeetingReportRepository;
import com.dps.teknokent.repository.PeerWeeklyReportRepository;

class CoordinatorPeerOverviewServiceTest {

	/** A Thursday; the week's report deadline is Monday 14 Dec, 23:59 in Istanbul. */
	private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
	private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");
	private static final Instant FROM = LocalDate.of(2026, 12, 10).atStartOfDay(ZONE).toInstant();
	private static final Instant TO = LocalDate.of(2026, 12, 17).atStartOfDay(ZONE).toInstant();

	private final ProgramFeatureAccess featureAccess = mock(ProgramFeatureAccess.class);
	private final MentorshipRequestRepository requests = mock(MentorshipRequestRepository.class);
	private final MeetingRepository meetings = mock(MeetingRepository.class);
	private final PeerMeetingReportRepository meetingReports = mock(PeerMeetingReportRepository.class);
	private final PeerWeeklyReportRepository weeklyReports = mock(PeerWeeklyReportRepository.class);
	private final IskurTaskRepository tasks = mock(IskurTaskRepository.class);
	private final IskurTeamChangeRequestRepository teamChanges = mock(IskurTeamChangeRequestRepository.class);
	private final IskurWorkWeekRepository workWeeks = mock(IskurWorkWeekRepository.class);
	private final IskurWorkDayRepository workDays = mock(IskurWorkDayRepository.class);
	private final AppUserRepository users = mock(AppUserRepository.class);
	private final AppUser actor = user("Koordinatör");
	private final AppUser mentor = user("Ece Mentor");
	private final AppUser mentee = user("Can Mentee");
	private final List<MentorshipRequest> rows = new ArrayList<>();
	private final List<Meeting> booked = new ArrayList<>();
	private CoordinatorPeerOverviewService service;
	private Program program;

	@BeforeEach
	void setUp() {
		PeerReportCalendar calendar = new PeerReportCalendar(ZONE, Clock.fixed(NOW, ZoneOffset.UTC));
		service = new CoordinatorPeerOverviewService(featureAccess, requests, meetings, meetingReports, weeklyReports,
				tasks, teamChanges, workWeeks, workDays, users, new PeerReportStatuses(weeklyReports, calendar),
				calendar);
		program = semester(true, true);
		when(featureAccess.of(any(), any())).thenAnswer(call -> call.<Program>getArgument(1).features());
		when(requests.findByProgramIdInAndStatusIn(anyCollection(), anyCollection())).thenReturn(rows);
		when(meetings.findByMentorshipRequestIdIn(anyCollection())).thenReturn(booked);
	}

	@Test
	void aStartupProgramHasNoPeerSide() {
		Program startups = new Program();
		startups.setId(UUID.randomUUID());
		startups.setProgramType(ProgramType.STARTUP_MENTORING);
		startups.setStatus(ProgramStatus.ACTIVE);

		assertThat(service.of(actor, List.of(startups), NOW, FROM, TO))
				.isEqualTo(CoordinatorPeerOverviewService.Overview.NONE);
		verifyNoInteractions(requests, meetings, tasks, teamChanges, workWeeks, weeklyReports);
	}

	@Test
	void aCoordinatorWhoDoesNotRunPeerMentoringOrIskurGetsNothingFromIt() {
		doReturn(EnumSet.of(ProgramFeature.OFFICE_HOURS)).when(featureAccess).of(any(), any());

		assertThat(service.of(actor, List.of(program), NOW, FROM, TO))
				.isEqualTo(CoordinatorPeerOverviewService.Overview.NONE);
		verifyNoInteractions(requests, tasks);
	}

	@Test
	void aDraftSemesterHasNoPeerSideYet() {
		program.setStatus(ProgramStatus.DRAFT);

		assertThat(service.of(actor, List.of(program), NOW, FROM, TO))
				.isEqualTo(CoordinatorPeerOverviewService.Overview.NONE);
	}

	@Test
	void countsActiveAndStaleMatchesAndListsWhatWaits() {
		match(MentorshipRequestStatus.ACCEPTED, days(-2));
		MentorshipRequest unscheduled = match(MentorshipRequestStatus.ACCEPTED, days(-5));
		MentorshipRequest neverMet = match(MentorshipRequestStatus.ACCEPTED, days(-20));
		MentorshipRequest metLately = match(MentorshipRequestStatus.ACCEPTED, days(-30));
		session(metLately, days(-5), MeetingStatus.SCHEDULED);
		MentorshipRequest metLongAgo = match(MentorshipRequestStatus.ACCEPTED, days(-40));
		session(metLongAgo, days(-20), MeetingStatus.SCHEDULED);
		session(metLongAgo, days(-3), MeetingStatus.CANCELLED);
		MentorshipRequest planned = match(MentorshipRequestStatus.ACCEPTED, days(-40));
		session(planned, days(-30), MeetingStatus.SCHEDULED);
		Meeting next = session(planned, NOW.plus(2, ChronoUnit.HOURS), MeetingStatus.SCHEDULED);
		match(MentorshipRequestStatus.CANCELLED, days(-40));
		MentorshipRequest oldRequest = match(MentorshipRequestStatus.PENDING, null);
		oldRequest.setCreatedAt(days(-5));
		match(MentorshipRequestStatus.PENDING, null).setCreatedAt(days(-1));
		match(MentorshipRequestStatus.ACCEPTED, days(-30)).setSupportArea("Pazarlama");

		var overview = service.of(actor, List.of(program), NOW, FROM, TO);

		// Not the ended match, nor the request for something that is no peer category.
		assertThat(overview.activeMatches()).isEqualTo(6);
		assertThat(overview.mentees()).containsExactly(mentee.getId());
		assertThat(overview.mentors()).containsExactly(mentor.getId());
		// The one that never met in 20 days and the one whose last session was 20 days ago.
		assertThat(overview.stale()).isEqualTo(2);
		// Each waits since its acceptance or its last session; the planned one and the cancelled session never count.
		assertThat(overview.staleMatches()).extracting(CoordinatorOverviewResponse.PeerWait::requestId,
				CoordinatorOverviewResponse.PeerWait::waitingDays)
				.containsExactlyInAnyOrder(tuple(neverMet.getId(), 20), tuple(metLongAgo.getId(), 20));
		// The earliest acceptance among the active matches.
		assertThat(overview.firstMatchedAt()).isEqualTo(days(-40));
		assertThat(overview.slowMentors()).containsExactly(mentor.getId());
		assertThat(overview.unscheduledMatches()).extracting(CoordinatorOverviewResponse.PeerWait::requestId,
				CoordinatorOverviewResponse.PeerWait::waitingDays)
				.containsExactly(tuple(neverMet.getId(), 20), tuple(unscheduled.getId(), 5));
		assertThat(overview.waitingRequests()).extracting(CoordinatorOverviewResponse.PeerWait::requestId,
				CoordinatorOverviewResponse.PeerWait::menteeName)
				.containsExactly(tuple(oldRequest.getId(), "Can Mentee"));

		var session = overview.nextSession();
		assertThat(session).isNotNull();
		assertThat(session.meetingId()).isEqualTo(next.getId());
		assertThat(session.peer()).isTrue();
		assertThat(session.organizationName()).isEqualTo("Can Mentee");
		assertThat(session.sequence()).isEqualTo(2);
	}

	@Test
	void aStudentWaitsOnlyWhileTheyHaveARequestOpenAndNoActiveMatch() {
		match(MentorshipRequestStatus.ACCEPTED, days(-3));
		match(MentorshipRequestStatus.PENDING, null);
		AppUser waiting = user("Su Mentee");
		match(MentorshipRequestStatus.PENDING, null).setRequester(waiting);
		match(MentorshipRequestStatus.PENDING, null).setRequester(waiting);
		AppUser ended = user("Ali Mentee");
		match(MentorshipRequestStatus.CANCELLED, days(-30)).setRequester(ended);
		match(MentorshipRequestStatus.PENDING, null).setRequester(ended);
		match(MentorshipRequestStatus.PENDING, null).setSupportArea("Pazarlama");

		var overview = service.of(actor, List.of(program), NOW, FROM, TO);

		// Not the matched student asking again, nor a request for something that is no peer category.
		assertThat(overview.waitingMentees()).containsExactlyInAnyOrder(waiting.getId(), ended.getId());
	}

	@Test
	void theNextReportDeadlineIsTheComingMondayAtOneMinuteToMidnight() {
		Instant mondayDue = Instant.parse("2026-12-14T20:59:00Z");

		assertThat(service.nextReportDue(NOW)).isEqualTo(mondayDue);
		// On the Monday itself, until the minute passes.
		assertThat(service.nextReportDue(Instant.parse("2026-12-14T20:00:00Z"))).isEqualTo(mondayDue);
		assertThat(service.nextReportDue(mondayDue)).isEqualTo(mondayDue);
		// Tuesday 00:00 in Istanbul already waits for the next Monday.
		assertThat(service.nextReportDue(Instant.parse("2026-12-14T21:00:00Z")))
				.isEqualTo(Instant.parse("2026-12-21T20:59:00Z"));
		assertThat(service.nextReportDue(Instant.parse("2026-12-14T21:30:00Z")))
				.isEqualTo(Instant.parse("2026-12-21T20:59:00Z"));
	}

	@Test
	void theWeekHoldsBookedSessionsAndTheWeeklyReportDeadline() {
		MentorshipRequest match = match(MentorshipRequestStatus.ACCEPTED, days(-10));
		Meeting soon = session(match, days(1), MeetingStatus.SCHEDULED);
		session(match, days(9), MeetingStatus.SCHEDULED);
		session(match, days(2), MeetingStatus.CANCELLED);

		var agenda = service.of(actor, List.of(program), NOW, FROM, TO).agenda();

		assertThat(agenda).extracting(CoordinatorOverviewResponse.AgendaItem::kind,
				CoordinatorOverviewResponse.AgendaItem::subtitle, CoordinatorOverviewResponse.AgendaItem::at)
				.containsExactly(
						tuple(CoordinatorAgendaKind.MEETING, "Ece Mentor ↔ Can Mentee", soon.getScheduledAt()),
						tuple(CoordinatorAgendaKind.DEADLINE, "İŞKUR 26-27",
								Instant.parse("2026-12-14T20:59:00Z")));
	}

	@Test
	void overdueCountsLateMeetingReportsAndOverdueIskurTasks() {
		MentorshipRequest match = match(MentorshipRequestStatus.ACCEPTED, days(-30));
		Meeting reported = session(match, days(-10), MeetingStatus.SCHEDULED);
		Meeting draftOnly = session(match, days(-9), MeetingStatus.SCHEDULED);
		session(match, days(-8), MeetingStatus.SCHEDULED);
		Meeting noShow = session(match, days(-7), MeetingStatus.SCHEDULED);
		noShow.setNoShowAt(days(-7));
		session(match, NOW.minus(Duration.ofHours(20)), MeetingStatus.SCHEDULED);
		MentorshipRequest ended = match(MentorshipRequestStatus.CANCELLED, days(-30));
		session(ended, days(-6), MeetingStatus.SCHEDULED);
		when(meetingReports.findByMeetingIdIn(anyCollection())).thenReturn(List.of(
				report(reported, PeerReportStatus.IN_REVIEW, false),
				report(draftOnly, PeerReportStatus.DRAFT, false)));
		when(tasks.countByProgramIdInAndStatusAndDueDateBefore(anyCollection(), eq(IskurTaskStatus.OPEN),
				eq(LocalDate.of(2026, 12, 10)))).thenReturn(2L);

		// The draft's, the unreported one's and the ended match's; not the no-show or the one still in its 48 hours.
		assertThat(service.of(actor, List.of(program), NOW, FROM, TO).overdue()).isEqualTo(5);
	}

	@Test
	void withoutIskurOnlyThePeerSideCounts() {
		program = semester(true, false);

		service.of(actor, List.of(program), NOW, FROM, TO);

		verifyNoInteractions(tasks, teamChanges, workWeeks);
	}

	@Test
	void needsCoordinatorCountsFlaggedReportsStillInReviewTeamChangesAndRecentObjections() {
		MentorshipRequest match = match(MentorshipRequestStatus.ACCEPTED, days(-30));
		Meeting held = session(match, days(-3), MeetingStatus.SCHEDULED);
		Meeting other = session(match, days(-4), MeetingStatus.SCHEDULED);
		when(meetingReports.findByProgramIdInAndStatusInOrderBySubmittedAtAsc(anyCollection(), anyCollection()))
				.thenReturn(List.of(report(held, PeerReportStatus.IN_REVIEW, true),
						report(other, PeerReportStatus.IN_REVIEW, false)));
		when(meetings.findAllById(any())).thenReturn(List.of(held, other));
		when(teamChanges.countByProgramIdInAndStatus(anyCollection(), eq(IskurTeamChangeStatus.PENDING)))
				.thenReturn(1L);
		when(workWeeks.countByProgramIdInAndObjectedAtAfter(anyCollection(), eq(days(-14)))).thenReturn(2L);
		when(workDays.countObjectedAfter(anyCollection(), eq(days(-14)))).thenReturn(3L);

		assertThat(service.of(actor, List.of(program), NOW, FROM, TO).needsCoordinator()).isEqualTo(7);
	}

	@Test
	void aFlaggedReportOfAnApprovedWeekNoLongerWaits() {
		MentorshipRequest match = match(MentorshipRequestStatus.ACCEPTED, days(-30));
		Meeting held = session(match, days(-3), MeetingStatus.SCHEDULED);
		when(meetingReports.findByProgramIdInAndStatusInOrderBySubmittedAtAsc(anyCollection(), anyCollection()))
				.thenReturn(List.of(report(held, PeerReportStatus.IN_REVIEW, true)));
		when(meetings.findAllById(any())).thenReturn(List.of(held));
		when(weeklyReports.findByMentorIdAndWeekStart(eq(mentor.getId()), any()))
				.thenReturn(Optional.of(week(PeerReportStatus.APPROVED, days(-1))));

		assertThat(service.of(actor, List.of(program), NOW, FROM, TO).needsCoordinator()).isZero();
	}

	@Test
	void aFlaggedReportWhoseWeekRanOutItsSevenDaysNoLongerWaits() {
		MentorshipRequest match = match(MentorshipRequestStatus.ACCEPTED, days(-30));
		Meeting held = session(match, days(-12), MeetingStatus.SCHEDULED);
		when(meetingReports.findByProgramIdInAndStatusInOrderBySubmittedAtAsc(anyCollection(), anyCollection()))
				.thenReturn(List.of(report(held, PeerReportStatus.IN_REVIEW, true)));
		when(meetings.findAllById(any())).thenReturn(List.of(held));
		when(weeklyReports.findByMentorIdAndWeekStart(eq(mentor.getId()), any()))
				.thenReturn(Optional.of(week(PeerReportStatus.IN_REVIEW, days(-8))));

		assertThat(service.of(actor, List.of(program), NOW, FROM, TO).needsCoordinator()).isZero();
	}

	@Test
	void reportsToReviewAreTheWeeksStillInReviewAndNeverTheCallersOwn() {
		PeerWeeklyReport waiting = week(PeerReportStatus.IN_REVIEW, days(-2));
		PeerWeeklyReport ownWeek = week(PeerReportStatus.IN_REVIEW, days(-1));
		ownWeek.setMentorId(actor.getId());
		PeerWeeklyReport pastItsDays = week(PeerReportStatus.IN_REVIEW, days(-8));
		when(weeklyReports.findByProgramIdInAndStatusInOrderBySubmittedAtAsc(anyCollection(), anyCollection()))
				.thenReturn(List.of(pastItsDays, waiting, ownWeek));
		when(users.findAllById(any())).thenReturn(List.of(mentor));

		var reports = service.of(actor, List.of(program), NOW, FROM, TO).reportsToReview();

		assertThat(reports).extracting(CoordinatorOverviewResponse.ReportToReview::reportId,
				CoordinatorOverviewResponse.ReportToReview::mentorName,
				CoordinatorOverviewResponse.ReportToReview::programName,
				CoordinatorOverviewResponse.ReportToReview::waitingDays)
				.containsExactly(tuple(waiting.getId(), "Ece Mentor", "İŞKUR 26-27", 2));
	}

	@Test
	void aMatchWithASessionAheadIsNeverStale() {
		MentorshipRequest match = match(MentorshipRequestStatus.ACCEPTED, days(-60));
		Meeting longAgo = session(match, days(-50), MeetingStatus.SCHEDULED);
		Meeting ahead = session(match, days(3), MeetingStatus.SCHEDULED);

		assertThat(CoordinatorPeerOverviewService.isStale(match, List.of(longAgo, ahead), NOW)).isFalse();
		assertThat(CoordinatorPeerOverviewService.isStale(match, List.of(longAgo), NOW)).isTrue();
		assertThat(CoordinatorPeerOverviewService.isStale(match(MentorshipRequestStatus.ACCEPTED, days(-13)),
				List.of(), NOW)).isFalse();
	}

	@Test
	void theTakvimGetsTheSessionsInRangeNumberedWithinTheirMatchAlsoOfAnEndedMatch() {
		MentorshipRequest current = match(MentorshipRequestStatus.ACCEPTED, days(-30));
		session(current, days(-10), MeetingStatus.SCHEDULED);
		session(current, days(-3), MeetingStatus.CANCELLED);
		Meeting second = session(current, days(2), MeetingStatus.SCHEDULED);
		session(current, days(9), MeetingStatus.SCHEDULED);
		MentorshipRequest ended = match(MentorshipRequestStatus.CANCELLED, days(-20));
		Meeting endedSession = session(ended, days(1), MeetingStatus.COMPLETED);
		session(ended, days(3), MeetingStatus.CANCELLED);
		MentorshipRequest startupStyle = match(MentorshipRequestStatus.ACCEPTED, days(-20));
		startupStyle.setSupportArea("Pazarlama");
		session(startupStyle, days(2), MeetingStatus.SCHEDULED);

		var sessions = service.sessions(actor, List.of(program), FROM, TO);

		assertThat(sessions).extracting(CoordinatorPeerOverviewService.PlacedSession::meeting)
				.containsExactly(endedSession, second);
		assertThat(sessions).extracting(CoordinatorPeerOverviewService.PlacedSession::sequence).containsExactly(1, 2);
		assertThat(sessions).allSatisfy(session -> assertThat(session.program()).isSameAs(program));
		verify(requests).findByProgramIdInAndStatusIn(Set.of(program.getId()),
				EnumSet.of(MentorshipRequestStatus.ACCEPTED, MentorshipRequestStatus.CANCELLED));
	}

	@Test
	void theTakvimGetsNoPeerSessionsWhereTheCoordinatorDoesNotRunPeerMentoring() {
		doReturn(EnumSet.of(ProgramFeature.ISKUR)).when(featureAccess).of(any(), any());

		assertThat(service.sessions(actor, List.of(program), FROM, TO)).isEmpty();
		verifyNoInteractions(requests, meetings);
	}

	private static Instant days(long offset) {
		return NOW.plus(Duration.ofDays(offset));
	}

	private static Program semester(boolean peer, boolean iskur) {
		Program semester = new Program();
		semester.setId(UUID.randomUUID());
		semester.setName("İŞKUR 26-27");
		semester.setProgramType(ProgramType.SEMESTER);
		semester.setStatus(ProgramStatus.ACTIVE);
		semester.setPeerMentoringEnabled(peer);
		semester.setIskurEnabled(iskur);
		return semester;
	}

	private MentorshipRequest match(MentorshipRequestStatus status, Instant acceptedAt) {
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setProgram(program);
		request.setMentor(mentor);
		request.setRequester(mentee);
		request.setSupportArea("CAREER_INTERNSHIP");
		request.setStatus(status);
		request.setAcceptedAt(acceptedAt);
		request.setCreatedAt(acceptedAt == null ? NOW : acceptedAt.minus(Duration.ofDays(1)));
		rows.add(request);
		return request;
	}

	private Meeting session(MentorshipRequest request, Instant at, MeetingStatus status) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMentorshipRequest(request);
		meeting.setMentor(request.getMentor());
		Organization own = new Organization();
		own.setId(UUID.randomUUID());
		meeting.setOrganization(own);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(45);
		meeting.setStatus(status);
		booked.add(meeting);
		return meeting;
	}

	private PeerMeetingReport report(Meeting meeting, PeerReportStatus status, boolean flagged) {
		PeerMeetingReport report = new PeerMeetingReport();
		report.setId(UUID.randomUUID());
		report.setMeetingId(meeting.getId());
		report.setMentorId(mentor.getId());
		report.setProgramId(program.getId());
		report.setStatus(status);
		report.setCoordinatorSupportNeeded(flagged);
		return report;
	}

	private PeerWeeklyReport week(PeerReportStatus status, Instant submittedAt) {
		PeerWeeklyReport week = new PeerWeeklyReport();
		week.setId(UUID.randomUUID());
		week.setMentorId(mentor.getId());
		week.setProgramId(program.getId());
		week.setWeekStart(LocalDate.of(2026, 11, 30));
		week.setStatus(status);
		week.setSubmittedAt(submittedAt);
		return week;
	}

	private static AppUser user(String name) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		return user;
	}
}
