package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.PeerSessionState;
import com.dps.teknokent.dto.responses.ProgramPeerSessionsResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.PeerMeetingReport;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.repository.PeerMeetingReportRepository;

class ProgramPeerSessionServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
	private static final LocalDate FROM = LocalDate.of(2026, 12, 1);
	private static final LocalDate TO = LocalDate.of(2026, 12, 31);
	private static final ProgramPeerSessionService.Filter ALL = new ProgramPeerSessionService.Filter(FROM, TO, null,
			null, null);

	private final ProgramReportService report = mock(ProgramReportService.class);
	private final MeetingFeedbackRepository feedback = mock(MeetingFeedbackRepository.class);
	private final PeerMeetingReportRepository reports = mock(PeerMeetingReportRepository.class);
	private final PeerReportReviewService review = mock(PeerReportReviewService.class);
	private final UUID actor = UUID.randomUUID();
	private final Program program = new Program();
	private ProgramPeerSessionService service;
	private AppUser mentor;
	private AppUser mentee;

	@BeforeEach
	void setUp() {
		program.setId(UUID.randomUUID());
		service = new ProgramPeerSessionService(report, feedback,
				new SessionMinutes(reports), review, Clock.fixed(NOW, ZoneOffset.UTC));
		when(report.peerProgram(actor, program.getId())).thenReturn(program);
		mentor = user("Mert Demir");
		mentee = user("Ayşe Yıldız");
	}

	@Test
	void aCancelledSessionStaysCancelledAndOneAheadOrStillGoingOnIsPlannedUntilItEnds() {
		Meeting cancelledButHeld = meeting(NOW.minusSeconds(3600), MeetingStatus.CANCELLED);
		cancelledButHeld.setHeldConfirmedAt(NOW);
		Meeting ahead = meeting(NOW.plusSeconds(60), MeetingStatus.SCHEDULED);
		Meeting goingOn = meeting(NOW.minusSeconds(60), MeetingStatus.SCHEDULED);
		Meeting heldWhileGoingOn = meeting(NOW.minusSeconds(60), MeetingStatus.SCHEDULED);
		heldWhileGoingOn.setHeldConfirmedAt(NOW);
		Meeting endedNow = meeting(NOW.minusSeconds(45 * 60), MeetingStatus.SCHEDULED);

		assertThat(ProgramPeerSessionService.stateOf(cancelledButHeld, NOW)).isEqualTo(PeerSessionState.CANCELLED);
		assertThat(ProgramPeerSessionService.stateOf(ahead, NOW)).isEqualTo(PeerSessionState.PLANNED);
		assertThat(ProgramPeerSessionService.stateOf(goingOn, NOW)).isEqualTo(PeerSessionState.PLANNED);
		assertThat(ProgramPeerSessionService.stateOf(heldWhileGoingOn, NOW)).isEqualTo(PeerSessionState.HELD);
		assertThat(ProgramPeerSessionService.stateOf(endedNow, NOW)).isEqualTo(PeerSessionState.UNMARKED);
	}

	@Test
	void theRatingIsTheMenteesOwnAverageLeavingOutAnythingOffTheScale() {
		Meeting session = meeting(NOW.minusSeconds(3600), MeetingStatus.SCHEDULED);
		when(report.peerSessionsIn(program, FROM, TO)).thenReturn(List.of(session));
		when(feedback.findByMeetingIdIn(any())).thenReturn(List.of(
				feedback(session, mentee, List.of(4, 5, 0, 9)),
				feedback(session, mentor, List.of(1))));

		ProgramPeerSessionsResponse result = service.sessions(actor, program.getId(), ALL, 0, 20);

		assertThat(result.sessions().content()).singleElement()
				.extracting(ProgramPeerSessionsResponse.Row::rating).isEqualTo(4.5);
	}

	@Test
	void anUnratedOrOnlyOffScaleSessionHasNoRating() {
		Meeting session = meeting(NOW.minusSeconds(3600), MeetingStatus.SCHEDULED);
		when(report.peerSessionsIn(program, FROM, TO)).thenReturn(List.of(session));
		when(feedback.findByMeetingIdIn(any())).thenReturn(List.of(feedback(session, mentee, List.of(0))));

		assertThat(service.sessions(actor, program.getId(), ALL, 0, 20).sessions().content()).singleElement()
				.extracting(ProgramPeerSessionsResponse.Row::rating).isNull();
	}

	@Test
	void aSessionShowsTheLengthInItsSentReport() {
		Meeting session = meeting(NOW.minusSeconds(3600), MeetingStatus.SCHEDULED);
		when(report.peerSessionsIn(program, FROM, TO)).thenReturn(List.of(session));
		PeerMeetingReport sent = new PeerMeetingReport();
		sent.setMeetingId(session.getId());
		sent.setActualDurationMinutes(35);
		sent.submit(NOW);
		when(reports.findByMeetingIdIn(List.of(session.getId()))).thenReturn(List.of(sent));

		assertThat(service.sessions(actor, program.getId(), ALL, 0, 20).sessions().content()).singleElement()
				.extracting(ProgramPeerSessionsResponse.Row::durationMinutes).isEqualTo(35);
	}

	@Test
	void thePageIsKeptInBoundsAndAPageBeyondTheEndIsEmpty() {
		List<Meeting> sessions = new ArrayList<>();
		for (int i = 0; i < 3; i++) {
			sessions.add(meeting(NOW.minusSeconds(3600L * (i + 1)), MeetingStatus.SCHEDULED));
		}
		when(report.peerSessionsIn(program, FROM, TO)).thenReturn(sessions);

		ProgramPeerSessionsResponse huge = service.sessions(actor, program.getId(), ALL, -1, 10_000);
		ProgramPeerSessionsResponse beyond = service.sessions(actor, program.getId(), ALL, 5, 2);

		assertThat(huge.sessions().page()).isZero();
		assertThat(huge.sessions().size()).isEqualTo(ProgramPeerSessionService.MAX_PAGE_SIZE);
		assertThat(huge.sessions().content()).hasSize(3);
		assertThat(beyond.sessions().content()).isEmpty();
		assertThat(beyond.sessions().totalElements()).isEqualTo(3);
	}

	@Test
	void sessionsAtOneTimeKeepTheirOrderAcrossPages() {
		Meeting later = meeting(NOW.minusSeconds(60), MeetingStatus.SCHEDULED);
		Meeting first = meeting(NOW.minusSeconds(3600), MeetingStatus.SCHEDULED);
		Meeting second = meeting(NOW.minusSeconds(3600), MeetingStatus.SCHEDULED);
		first.setId(UUID.fromString("00000000-0000-0000-0000-000000000001"));
		second.setId(UUID.fromString("00000000-0000-0000-0000-000000000002"));
		when(report.peerSessionsIn(program, FROM, TO)).thenReturn(List.of(second, later, first));

		List<UUID> pageOne = service.sessions(actor, program.getId(), ALL, 0, 2).sessions().content().stream()
				.map(ProgramPeerSessionsResponse.Row::meetingId).toList();
		List<UUID> pageTwo = service.sessions(actor, program.getId(), ALL, 1, 2).sessions().content().stream()
				.map(ProgramPeerSessionsResponse.Row::meetingId).toList();

		assertThat(pageOne).containsExactly(later.getId(), first.getId());
		assertThat(pageTwo).containsExactly(second.getId());
	}

	@Test
	void aRangeOfMoreThanAYearIsRefusedBeforeAnythingIsLoaded() {
		ProgramPeerSessionService.Filter longer = new ProgramPeerSessionService.Filter(FROM,
				FROM.plusYears(1).plusDays(1),
				null, null, null);
		ProgramPeerSessionService.Filter oneYear = new ProgramPeerSessionService.Filter(FROM, FROM.plusYears(1), null,
				null, null);

		assertThatThrownBy(() -> service.sessions(actor, program.getId(), longer, 0, 20))
				.isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> service.allSessions(actor, program.getId(), longer))
				.isInstanceOf(InvalidRequestException.class);
		verify(report, never()).peerSessionsIn(any(), any(), any());
		service.sessions(actor, program.getId(), oneYear, 0, 20);
		verify(report).peerSessionsIn(program, FROM, FROM.plusYears(1));
	}

	@Test
	void theFilterChoicesAreEveryoneInTheDaysOnceInTurkishOrderWhateverElseIsFiltered() {
		AppUser cagla = user("Çağla Er");
		AppUser zeynep = user("Zeynep Ak");
		Meeting withMentee = meeting(NOW.minusSeconds(3600), MeetingStatus.SCHEDULED);
		Meeting again = meeting(NOW.minusSeconds(7200), MeetingStatus.SCHEDULED);
		Meeting other = meeting(NOW.minusSeconds(9000), MeetingStatus.SCHEDULED);
		other.getMentorshipRequest().setRequester(zeynep);
		other.getMentorshipRequest().setMentor(cagla);
		other.setMentor(cagla);
		when(report.peerSessionsIn(program, FROM, TO)).thenReturn(List.of(withMentee, again, other));

		ProgramPeerSessionsResponse result = service.sessions(actor, program.getId(),
				new ProgramPeerSessionService.Filter(FROM, TO, mentor.getId(), null, PeerSessionState.HELD), 0, 20);

		assertThat(result.sessions().content()).isEmpty();
		assertThat(result.mentors()).extracting(ProgramPeerSessionsResponse.Person::name)
				.containsExactly("Çağla Er", "Mert Demir");
		assertThat(result.mentees()).extracting(ProgramPeerSessionsResponse.Person::name)
				.containsExactly("Ayşe Yıldız", "Zeynep Ak");
	}

	@Test
	void noSessionsNeedNoFeedbackLookupAndTheExportTakesEveryRow() {
		when(report.peerSessionsIn(program, FROM, TO)).thenReturn(List.of());

		ProgramPeerSessionsResponse all = service.allSessions(actor, program.getId(), ALL);

		assertThat(all.sessions().content()).isEmpty();
		assertThat(all.from()).isEqualTo(FROM);
		verify(feedback, never()).findByMeetingIdIn(any());
	}

	private Meeting meeting(Instant at, MeetingStatus status) {
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setRequester(mentee);
		request.setMentor(mentor);
		request.setSupportArea("CAREER_INTERNSHIP");
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMentorshipRequest(request);
		meeting.setMentor(mentor);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(45);
		meeting.setStatus(status);
		return meeting;
	}

	private static MeetingFeedback feedback(Meeting meeting, AppUser author, List<Integer> ratings) {
		MeetingFeedback item = new MeetingFeedback();
		item.setMeeting(meeting);
		item.setAuthor(author);
		item.getRatings().addAll(ratings);
		return item;
	}

	private static AppUser user(String name) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		return user;
	}
}
