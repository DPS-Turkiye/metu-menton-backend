package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingProposalStatus;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerSessionState;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.dto.responses.CoordinatorPeerMatchResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingProposal;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.PeerMeetingReport;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.MeetingProposalRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.PeerMeetingReportRepository;

class CoordinatorPeerMatchServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");

	private final CoordinatorProgramService programs = mock(CoordinatorProgramService.class);
	private final ProgramFeatureAccess featureAccess = mock(ProgramFeatureAccess.class);
	private final ProgramReportService report = mock(ProgramReportService.class);
	private final MentorshipRequestRepository requests = mock(MentorshipRequestRepository.class);
	private final MeetingRepository meetings = mock(MeetingRepository.class);
	private final MeetingProposalRepository proposals = mock(MeetingProposalRepository.class);
	private final PeerMeetingReportRepository reports = mock(PeerMeetingReportRepository.class);
	private final UUID actorId = UUID.randomUUID();
	private final AppUser actor = new AppUser();
	private final List<Meeting> booked = new ArrayList<>();
	private CoordinatorPeerMatchService service;
	private Program program;

	@BeforeEach
	void setUp() {
		actor.setId(actorId);
		service = new CoordinatorPeerMatchService(programs, featureAccess, report, requests, meetings, proposals,
				new SessionMinutes(reports), Clock.fixed(NOW, ZoneOffset.UTC));
		program = program("Akran Mentörlüğü", ProgramType.PEER_MENTORING, ProgramStatus.ACTIVE);
		when(report.requireNamedReportReader(actorId, program.getId())).thenReturn(program);
		when(meetings.findByMentorshipRequestIdIn(any())).thenReturn(booked);
	}

	@Test
	void ongoingMatchesComeFirstByTheirNextSessionThenByLatestActivityAndEndedOnesLast() {
		MentorshipRequest noSession = request("CAREER_INTERNSHIP", MentorshipRequestStatus.ACCEPTED, days(-20));
		MentorshipRequest later = request("CAREER_INTERNSHIP", MentorshipRequestStatus.ACCEPTED, days(-30));
		meeting(later, days(5), MeetingStatus.SCHEDULED);
		MentorshipRequest sooner = request("CAREER_INTERNSHIP", MentorshipRequestStatus.ACCEPTED, days(-30));
		meeting(sooner, days(1), MeetingStatus.SCHEDULED);
		MentorshipRequest heldLately = request("CAREER_INTERNSHIP", MentorshipRequestStatus.ACCEPTED, days(-30));
		meeting(heldLately, days(-2), MeetingStatus.SCHEDULED).setHeldConfirmedAt(days(-2));
		MentorshipRequest ended = request("CAREER_INTERNSHIP", MentorshipRequestStatus.CANCELLED, days(-40));
		ended.setCancelledAt(days(-1));
		meeting(ended, days(3), MeetingStatus.CANCELLED);
		MentorshipRequest endedEarlier = request("CAREER_INTERNSHIP", MentorshipRequestStatus.CANCELLED, days(-40));
		endedEarlier.setCancelledAt(days(-10));
		meeting(endedEarlier, days(10), MeetingStatus.CANCELLED);
		when(requests.findByProgramIdInAndStatusIn(any(), any()))
				.thenReturn(List.of(endedEarlier, ended, noSession, heldLately, later, sooner));

		List<CoordinatorPeerMatchResponse> rows = service.list(actorId, program.getId());

		assertThat(rows).extracting(CoordinatorPeerMatchResponse::requestId).containsExactly(
				sooner.getId(), later.getId(), noSession.getId(), heldLately.getId(), ended.getId(),
				endedEarlier.getId());
		CoordinatorPeerMatchResponse last = rows.get(4);
		assertThat(last.ended()).isTrue();
		assertThat(last.endedAt()).isEqualTo(days(-1));
		assertThat(last.sessions()).singleElement()
				.extracting(CoordinatorPeerMatchResponse.Session::state).isEqualTo(PeerSessionState.CANCELLED);
		assertThat(rows.get(2).sessions()).isEmpty();
		assertThat(rows.get(2).ended()).isFalse();
	}

	@Test
	void aRowNamesThePairTheProgramAndEverySessionNewestFirstWithItsState() {
		MentorshipRequest match = request("CAREER_INTERNSHIP", MentorshipRequestStatus.ACCEPTED, days(-10));
		Meeting held = meeting(match, days(-7), MeetingStatus.SCHEDULED);
		held.setHeldConfirmedAt(days(-7));
		PeerMeetingReport sent = new PeerMeetingReport();
		sent.setMeetingId(held.getId());
		sent.setActualDurationMinutes(35);
		sent.submit(days(-6));
		when(reports.findByMeetingIdIn(any())).thenReturn(List.of(sent));
		Meeting noShow = meeting(match, days(-3), MeetingStatus.SCHEDULED);
		noShow.setNoShowAt(days(-3));
		Meeting unmarked = meeting(match, days(-1), MeetingStatus.SCHEDULED);
		unmarked.setDurationMinutes(null);
		Meeting planned = meeting(match, days(2), MeetingStatus.SCHEDULED);
		when(requests.findByProgramIdInAndStatusIn(any(), any())).thenReturn(List.of(match));

		CoordinatorPeerMatchResponse row = service.list(actorId, program.getId()).getFirst();

		assertThat(row.programId()).isEqualTo(program.getId());
		assertThat(row.programName()).isEqualTo("Akran Mentörlüğü");
		assertThat(row.mentor().name()).isEqualTo("Mert Demir");
		assertThat(row.mentee().name()).isEqualTo("Ayşe Yıldız");
		assertThat(row.category()).isEqualTo(PeerTopicCategory.CAREER_INTERNSHIP);
		assertThat(row.format()).isEqualTo(PeerMeetingFormat.ONLINE);
		assertThat(row.matchedAt()).isEqualTo(days(-10));
		assertThat(row.endedAt()).isNull();
		assertThat(row.sessions()).extracting(CoordinatorPeerMatchResponse.Session::meetingId)
				.containsExactly(planned.getId(), unmarked.getId(), noShow.getId(), held.getId());
		assertThat(row.sessions()).extracting(CoordinatorPeerMatchResponse.Session::state).containsExactly(
				PeerSessionState.PLANNED, PeerSessionState.UNMARKED, PeerSessionState.NO_SHOW, PeerSessionState.HELD);
		assertThat(row.sessions().get(1).durationMinutes()).isZero();
		// The held session shows the length in its sent report, as the program report counts it.
		assertThat(row.sessions().get(3).durationMinutes()).isEqualTo(35);
	}

	@Test
	void aHandMadeMatchIsMarkedAndShowsTheTimeWaitingForBothStudentsUntilItEnds() {
		MentorshipRequest handMade = request("CAREER_INTERNSHIP", MentorshipRequestStatus.ACCEPTED, days(-1));
		handMade.setMatchedBy(actor);
		MentorshipRequest endedHandMade = request("CAREER_INTERNSHIP", MentorshipRequestStatus.CANCELLED, days(-3));
		endedHandMade.setMatchedBy(actor);
		endedHandMade.setCancelledAt(days(-1));
		MentorshipRequest asked = request("CAREER_INTERNSHIP", MentorshipRequestStatus.ACCEPTED, days(-2));
		when(requests.findByProgramIdInAndStatusIn(any(), any())).thenReturn(List.of(handMade, endedHandMade, asked));
		when(proposals.findByMentorshipRequestIdInAndStatus(any(), eq(MeetingProposalStatus.PENDING)))
				.thenReturn(List.of(pending(handMade, days(2)), pending(endedHandMade, days(3))));

		List<CoordinatorPeerMatchResponse> rows = service.list(actorId, program.getId());

		assertThat(rows)
				.extracting(CoordinatorPeerMatchResponse::requestId, CoordinatorPeerMatchResponse::matchedByCoordinator,
						CoordinatorPeerMatchResponse::proposedAt)
				.containsExactlyInAnyOrder(tuple(handMade.getId(), true, days(2)),
						tuple(endedHandMade.getId(), true, null), tuple(asked.getId(), false, null));
	}

	@Test
	void aStartupRequestInTheSameProgramIsNotAPeerMatch() {
		MentorshipRequest startup = request("Finansal model", MentorshipRequestStatus.ACCEPTED, days(-5));
		when(requests.findByProgramIdInAndStatusIn(any(), any())).thenReturn(List.of(startup));

		assertThat(service.list(actorId, program.getId())).isEmpty();
		verifyNoInteractions(meetings);
	}

	@Test
	void withoutAProgramTheScopeIsEveryRunningProgramWhosePeerMentoringIsTheCallers() {
		Program completed = program("Geçen dönem", ProgramType.PEER_MENTORING, ProgramStatus.COMPLETED);
		Program startups = program("Girişimler", ProgramType.STARTUP_MENTORING, ProgramStatus.ACTIVE);
		Program notMine = program("Başka alan", ProgramType.SEMESTER, ProgramStatus.ACTIVE);
		notMine.setFeatures(Set.of(ProgramFeature.PEER_MENTORING));
		Program officeHoursOnly = program("Ofis saatleri", ProgramType.SEMESTER, ProgramStatus.ACTIVE);
		officeHoursOnly.setFeatures(Set.of(ProgramFeature.OFFICE_HOURS));
		when(programs.requireCoordinatorOrAdmin(actorId)).thenReturn(actor);
		when(programs.managedPrograms(actor))
				.thenReturn(List.of(program, completed, startups, notMine, officeHoursOnly));
		when(featureAccess.opens(any(), any(), any())).thenReturn(true);
		when(featureAccess.opens(actor, notMine, ProgramFeature.PEER_MENTORING)).thenReturn(false);
		when(requests.findByProgramIdInAndStatusIn(List.of(program.getId()),
				Set.of(MentorshipRequestStatus.ACCEPTED, MentorshipRequestStatus.CANCELLED)))
				.thenReturn(List.of(request("CAREER_INTERNSHIP", MentorshipRequestStatus.ACCEPTED, days(-5))));

		assertThat(service.list(actorId, null)).singleElement()
				.extracting(CoordinatorPeerMatchResponse::programId).isEqualTo(program.getId());
	}

	@Test
	void aCallerWhoRunsNoPeerMentoringGetsAnEmptyListWithoutAQuery() {
		when(programs.requireCoordinatorOrAdmin(actorId)).thenReturn(actor);
		when(programs.managedPrograms(actor)).thenReturn(List.of());

		assertThat(service.list(actorId, null)).isEmpty();
		verifyNoInteractions(requests, meetings);
	}

	@Test
	void anyoneWhoIsNotACoordinatorOrAnAdminIsForbidden() {
		when(programs.requireCoordinatorOrAdmin(actorId)).thenThrow(new InvalidRequestException("not a coordinator"));

		assertThatThrownBy(() -> service.list(actorId, null))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
		verifyNoInteractions(requests, meetings);
	}

	@Test
	void oneProgramIsReadOnlyThroughTheNamedReportGate() {
		UUID other = UUID.randomUUID();
		when(report.requireNamedReportReader(actorId, other))
				.thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "not yours"));

		assertThatThrownBy(() -> service.list(actorId, other)).isInstanceOf(ResponseStatusException.class);
		verifyNoInteractions(requests, meetings);
	}

	private static MeetingProposal pending(MentorshipRequest request, Instant at) {
		MeetingProposal proposal = new MeetingProposal();
		proposal.setId(UUID.randomUUID());
		proposal.setMentorshipRequest(request);
		proposal.setScheduledAt(at);
		proposal.setStatus(MeetingProposalStatus.PENDING);
		return proposal;
	}

	private static Instant days(long offset) {
		return NOW.plus(Duration.ofDays(offset));
	}

	private MentorshipRequest request(String supportArea, MentorshipRequestStatus status, Instant acceptedAt) {
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setProgram(program);
		request.setMentor(user("Mert Demir"));
		request.setRequester(user("Ayşe Yıldız"));
		request.setSupportArea(supportArea);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(status);
		request.setAcceptedAt(acceptedAt);
		return request;
	}

	private Meeting meeting(MentorshipRequest request, Instant at, MeetingStatus status) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMentorshipRequest(request);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(45);
		meeting.setStatus(status);
		booked.add(meeting);
		return meeting;
	}

	private static Program program(String name, ProgramType type, ProgramStatus status) {
		Program program = new Program();
		program.setId(UUID.randomUUID());
		program.setName(name);
		program.setProgramType(type);
		program.setStatus(status);
		return program;
	}

	private static AppUser user(String name) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		return user;
	}
}
