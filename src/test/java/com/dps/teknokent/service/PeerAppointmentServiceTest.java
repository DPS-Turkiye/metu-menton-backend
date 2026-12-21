package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.AppointmentKind;
import com.dps.teknokent.domain.AppointmentStatus;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerReportStatus;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.AppointmentResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingAssistantShare;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.PeerMeetingReport;
import com.dps.teknokent.repository.MeetingAssistantShareRepository;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.PeerMeetingReportRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.ProposedSlots;

class PeerAppointmentServiceTest {

	private final PeerMentoringService peerMentoring = mock(PeerMentoringService.class);
	private final MentorshipRequestRepository requests = mock(MentorshipRequestRepository.class);
	private final MeetingRepository meetings = mock(MeetingRepository.class);
	private final MentorSlotHolds holds = mock(MentorSlotHolds.class);
	private final MeetingAssistantShareRepository shares = mock(MeetingAssistantShareRepository.class);
	private final PeerRecordingService recordings = mock(PeerRecordingService.class);
	private final MeetingFeedbackRepository feedback = mock(MeetingFeedbackRepository.class);
	private final PeerMeetingReportRepository reports = mock(PeerMeetingReportRepository.class);
	private PeerAppointmentService service;

	private AppUser ayse;
	private AppUser zeynep;
	private AppUser mehmet;

	@BeforeEach
	void setUp() {
		service = new PeerAppointmentService(peerMentoring, requests, meetings, holds, shares, recordings,
				feedback, reports);
		ayse = user("Ayşe Yılmaz");
		zeynep = user("Zeynep Demir");
		mehmet = user("Mehmet Kaya");
		when(peerMentoring.requireStudent(zeynep.getId())).thenReturn(zeynep);
		when(peerMentoring.departmentOf(ayse.getId(), null)).thenReturn("Bilgisayar Mühendisliği");
		when(peerMentoring.departmentOf(mehmet.getId(), null)).thenReturn("Elektrik-Elektronik Mühendisliği");
	}

	@Test
	void listsBookedPeerSessionsOnBothSidesSoonestFirst() {
		Instant later = Instant.parse("2026-11-20T09:00:00Z");
		Instant sooner = Instant.parse("2026-11-12T11:00:00Z");
		MentorshipRequest asMentee = request(zeynep, mehmet, "CAREER_INTERNSHIP", "CV'me bakar mısın?");
		MentorshipRequest asMentor = request(ayse, zeynep, "INTERNATIONAL", "Erasmus başvurusu");
		MentorshipRequest teknokent = request(zeynep, mehmet, "Fintech", "Girişim");
		MentorshipRequest unbooked = request(ayse, zeynep, "CAMPUS_LIFE", "Kulüpler");
		when(requests.findByRequesterIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of(asMentee, teknokent));
		when(requests.findByMentorIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of(asMentor, unbooked));
		when(meetings.findByMentorshipRequestIdIn(any())).thenAnswer(invocation -> {
			Collection<UUID> ids = invocation.getArgument(0);
			assertThat(ids).containsExactlyInAnyOrder(asMentee.getId(), asMentor.getId(), unbooked.getId());
			return List.of(meeting(asMentee, later, 45, MeetingStatus.SCHEDULED),
					meeting(asMentor, sooner, 30, MeetingStatus.CANCELLED));
		});

		List<AppointmentResponse> result = service.appointments(zeynep.getId());

		assertThat(result).extracting(AppointmentResponse::requestId).containsExactly(asMentor.getId(),
				asMentee.getId());
		AppointmentResponse mentoring = result.get(0);
		assertThat(mentoring.kind()).isEqualTo(AppointmentKind.PEER_MENTORING);
		assertThat(mentoring.side()).isEqualTo(UserRole.MENTOR);
		assertThat(mentoring.status()).isEqualTo(AppointmentStatus.CANCELLED);
		assertThat(mentoring.category()).isEqualTo(PeerTopicCategory.INTERNATIONAL);
		assertThat(mentoring.counterpart().fullName()).isEqualTo("Ayşe Yılmaz");
		assertThat(mentoring.counterpart().department()).isEqualTo("Bilgisayar Mühendisliği");
		assertThat(mentoring.endsAt()).isEqualTo(sooner.plusSeconds(30 * 60));
		AppointmentResponse mentee = result.get(1);
		assertThat(mentee.side()).isEqualTo(UserRole.MENTEE);
		assertThat(mentee.status()).isEqualTo(AppointmentStatus.CONFIRMED);
		assertThat(mentee.topic()).isEqualTo("CV'me bakar mısın?");
		assertThat(mentee.counterpart().userId()).isEqualTo(mehmet.getId());
		assertThat(mentee.onlineUrl()).isEqualTo("https://meet.google.com/abc-defg-hij");
	}

	@Test
	void aSessionCarriesItsRecordingAsTheViewersSideSeesItWithWhatIsStored() {
		Instant startsAt = Instant.parse("2026-11-20T09:00:00Z");
		MentorshipRequest asMentor = request(ayse, zeynep, "INTERNATIONAL", "Erasmus başvurusu");
		when(requests.findByRequesterIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of());
		when(requests.findByMentorIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of(asMentor));
		Meeting session = meeting(asMentor, startsAt, 45, MeetingStatus.SCHEDULED);
		when(meetings.findByMentorshipRequestIdIn(any())).thenReturn(List.of(session));
		MeetingAssistantShare stored = MeetingAssistantShare.emptyFor(session);
		when(shares.findByMeetingIdIn(List.of(session.getId()))).thenReturn(List.of(stored));
		AppointmentResponse.Recording recording = new AppointmentResponse.Recording(false, true, false, true, true,
				true, false, false, false, false, false, false, false, false, false);
		when(recordings.state(session, asMentor, true, stored)).thenReturn(recording);

		assertThat(service.appointments(zeynep.getId())).singleElement()
				.extracting(AppointmentResponse::recording).isEqualTo(recording);
	}

	@Test
	void aSessionCarriesWhetherItWasHeldOrANoShowAndWhetherTheViewerRatedIt() {
		Instant heldAt = Instant.parse("2026-11-12T12:00:00Z");
		Instant noShowAt = Instant.parse("2026-11-19T12:00:00Z");
		MentorshipRequest asMentee = request(zeynep, mehmet, "CAREER_INTERNSHIP", "CV'me bakar mısın?");
		when(requests.findByRequesterIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of(asMentee));
		when(requests.findByMentorIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of());
		Meeting held = meeting(asMentee, Instant.parse("2026-11-12T11:00:00Z"), 45, MeetingStatus.SCHEDULED);
		held.setHeldConfirmedAt(heldAt);
		Meeting missed = meeting(asMentee, Instant.parse("2026-11-19T11:00:00Z"), 45, MeetingStatus.SCHEDULED);
		missed.setNoShowAt(noShowAt);
		when(meetings.findByMentorshipRequestIdIn(any())).thenReturn(List.of(held, missed));
		MeetingFeedback rating = new MeetingFeedback();
		rating.setMeeting(held);
		when(feedback.findByMeetingIdInAndAuthorId(List.of(held.getId(), missed.getId()), zeynep.getId()))
				.thenReturn(List.of(rating));

		assertThat(service.appointments(zeynep.getId())).extracting(AppointmentResponse::outcome).containsExactly(
				new AppointmentResponse.Outcome(heldAt, null, true, false),
				new AppointmentResponse.Outcome(null, noShowAt, false, false));
	}

	// A sent report fixes the session as held, so the mentor's card shows the mark without its undo.
	@Test
	void aSessionCarriesWhetherItsReportIsSentAndADraftOrOneSentBackIsNot() {
		MentorshipRequest asMentor = request(ayse, zeynep, "CAREER_INTERNSHIP", "Staj başvurusu");
		when(requests.findByRequesterIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of());
		when(requests.findByMentorIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of(asMentor));
		Meeting sent = meeting(asMentor, Instant.parse("2026-11-12T11:00:00Z"), 45, MeetingStatus.SCHEDULED);
		Meeting draft = meeting(asMentor, Instant.parse("2026-11-13T11:00:00Z"), 45, MeetingStatus.SCHEDULED);
		Meeting sentBack = meeting(asMentor, Instant.parse("2026-11-14T11:00:00Z"), 45, MeetingStatus.SCHEDULED);
		when(meetings.findByMentorshipRequestIdIn(any())).thenReturn(List.of(sent, draft, sentBack));
		when(reports.findByMeetingIdIn(any())).thenReturn(List.of(report(sent, PeerReportStatus.IN_REVIEW),
				report(draft, PeerReportStatus.DRAFT), report(sentBack, PeerReportStatus.REVISION_REQUESTED)));

		assertThat(service.appointments(zeynep.getId())).extracting(item -> item.outcome().reportSent())
				.containsExactly(true, false, false);
	}

	private static PeerMeetingReport report(Meeting meeting, PeerReportStatus status) {
		PeerMeetingReport report = new PeerMeetingReport();
		report.setMeetingId(meeting.getId());
		report.setStatus(status);
		return report;
	}

	@Test
	void aSessionCarriesTheFormatTheStudentPickedAndAFaceToFaceOneItsPlace() {
		Instant later = Instant.parse("2026-11-20T09:00:00Z");
		Instant sooner = Instant.parse("2026-11-12T11:00:00Z");
		Instant earliest = Instant.parse("2026-11-10T11:00:00Z");
		MentorshipRequest faceToFace = request(zeynep, mehmet, "CAREER_INTERNSHIP", "CV'me bakar mısın?");
		faceToFace.setMeetingMode(MeetingMode.IN_PERSON);
		MentorshipRequest online = request(zeynep, ayse, "INTERNATIONAL", "Erasmus başvurusu");
		online.setMeetingMode(MeetingMode.ONLINE);
		MentorshipRequest older = request(zeynep, ayse, "CAMPUS_LIFE", "Kulüpler");
		older.setMeetingMode(MeetingMode.NO_PREFERENCE);
		when(requests.findByRequesterIdOrderByCreatedAtDesc(zeynep.getId()))
				.thenReturn(List.of(faceToFace, online, older));
		when(requests.findByMentorIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of());
		Meeting inPerson = meeting(faceToFace, earliest, 45, MeetingStatus.SCHEDULED);
		inPerson.setMeetLink(null);
		inPerson.setPlace("Kütüphane, 2. kat");
		when(meetings.findByMentorshipRequestIdIn(any())).thenReturn(List.of(inPerson,
				meeting(online, sooner, 45, MeetingStatus.SCHEDULED), meeting(older, later, 45,
						MeetingStatus.SCHEDULED)));

		List<AppointmentResponse> result = service.appointments(zeynep.getId());

		assertThat(result).extracting(AppointmentResponse::format).containsExactly(PeerMeetingFormat.IN_PERSON,
				PeerMeetingFormat.ONLINE, null);
		assertThat(result).extracting(AppointmentResponse::place).containsExactly("Kütüphane, 2. kat", null, null);
		assertThat(result.get(0).onlineUrl()).isNull();
	}

	@Test
	void aSentRequestThatStillHoldsItsTimeIsAPendingAppointmentAtThatTime() {
		Instant picked = Instant.now().plus(Duration.ofDays(1)).truncatedTo(ChronoUnit.MINUTES);
		Instant booked = picked.plus(Duration.ofDays(2));
		MentorshipRequest holding = pending(zeynep, mehmet, picked, Instant.now());
		holding.setMeetingMode(MeetingMode.ONLINE);
		MentorshipRequest withMeeting = request(zeynep, ayse, "INTERNATIONAL", "Erasmus");
		when(requests.findByRequesterIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of(holding,
				withMeeting));
		when(requests.findByMentorIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of());
		when(meetings.findByMentorshipRequestIdIn(any()))
				.thenReturn(List.of(meeting(withMeeting, booked, 45, MeetingStatus.SCHEDULED)));
		when(holds.minutesAt(mehmet.getId(), picked)).thenReturn(30);

		List<AppointmentResponse> result = service.appointments(zeynep.getId());

		assertThat(result).extracting(AppointmentResponse::status).containsExactly(AppointmentStatus.PENDING,
				AppointmentStatus.CONFIRMED);
		AppointmentResponse request = result.get(0);
		assertThat(request.id()).isEqualTo(holding.getId());
		assertThat(request.requestId()).isEqualTo(holding.getId());
		assertThat(request.kind()).isEqualTo(AppointmentKind.PEER_MENTORING);
		assertThat(request.side()).isEqualTo(UserRole.MENTEE);
		assertThat(request.category()).isEqualTo(PeerTopicCategory.CAREER_INTERNSHIP);
		assertThat(request.topic()).isEqualTo("CV'me bakar mısın?");
		assertThat(request.counterpart().userId()).isEqualTo(mehmet.getId());
		assertThat(request.counterpart().department()).isEqualTo("Elektrik-Elektronik Mühendisliği");
		assertThat(request.startsAt()).isEqualTo(picked);
		assertThat(request.endsAt()).isEqualTo(picked.plus(Duration.ofMinutes(30)));
		assertThat(request.onlineUrl()).isNull();
		assertThat(request.format()).isEqualTo(PeerMeetingFormat.ONLINE);
		assertThat(request.place()).isNull();
		assertThat(request.outcome()).isNull();
	}

	@Test
	void aSentFaceToFaceRequestShowsThePlaceItWasSentFor() {
		Instant picked = Instant.now().plus(Duration.ofDays(1)).truncatedTo(ChronoUnit.MINUTES);
		MentorshipRequest holding = pending(zeynep, mehmet, picked, Instant.now());
		holding.setMeetingMode(MeetingMode.IN_PERSON);
		holding.setMeetingPlace("Kütüphane, 2. kat");
		when(requests.findByRequesterIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of(holding));
		when(requests.findByMentorIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of());
		when(meetings.findByMentorshipRequestIdIn(any())).thenReturn(List.of());
		when(holds.minutesAt(mehmet.getId(), picked)).thenReturn(30);

		AppointmentResponse request = service.appointments(zeynep.getId()).getFirst();

		assertThat(request.format()).isEqualTo(PeerMeetingFormat.IN_PERSON);
		assertThat(request.place()).isEqualTo("Kütüphane, 2. kat");
	}

	@Test
	void aRequestNoLongerHoldingATimeAnsweredOtherwiseOrReceivedAsAMentorIsNoAppointment() {
		Instant picked = Instant.now().plus(Duration.ofDays(1)).truncatedTo(ChronoUnit.MINUTES);
		MentorshipRequest expired = pending(zeynep, mehmet, picked,
				Instant.now().minus(MentorSlotHolds.HOLD_FOR).minusSeconds(60));
		MentorshipRequest withdrawn = pending(zeynep, mehmet, picked, Instant.now());
		withdrawn.setStatus(MentorshipRequestStatus.WITHDRAWN);
		MentorshipRequest passed = pending(zeynep, mehmet, Instant.now().minus(Duration.ofHours(1))
				.truncatedTo(ChronoUnit.MINUTES), Instant.now().minus(Duration.ofHours(5)));
		MentorshipRequest received = pending(ayse, zeynep, picked, Instant.now());
		MentorshipRequest otherTimes = pending(zeynep, mehmet, picked, Instant.now());
		otherTimes.setStatus(MentorshipRequestStatus.COUNTER_PROPOSED);
		MentorshipRequest question = pending(zeynep, mehmet, picked, Instant.now());
		question.setStatus(MentorshipRequestStatus.MORE_INFO_REQUESTED);
		when(requests.findByRequesterIdOrderByCreatedAtDesc(zeynep.getId()))
				.thenReturn(List.of(expired, withdrawn, passed, otherTimes, question));
		when(requests.findByMentorIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of(received));
		when(meetings.findByMentorshipRequestIdIn(any())).thenReturn(List.of());

		assertThat(service.appointments(zeynep.getId())).isEmpty();
	}

	@Test
	void anAcceptedRequestShowsOnlyAsItsMeeting() {
		Instant picked = Instant.now().plus(Duration.ofDays(1)).truncatedTo(ChronoUnit.MINUTES);
		MentorshipRequest accepted = pending(zeynep, mehmet, picked, Instant.now());
		when(requests.findByRequesterIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of(accepted));
		when(requests.findByMentorIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of());
		when(meetings.findByMentorshipRequestIdIn(any()))
				.thenReturn(List.of(meeting(accepted, picked, 30, MeetingStatus.SCHEDULED)));

		assertThat(service.appointments(zeynep.getId())).singleElement()
				.satisfies(appointment -> assertThat(appointment.status()).isEqualTo(AppointmentStatus.CONFIRMED));
	}

	@Test
	void aStudentWithoutPeerRequestsHasNoAppointmentsAndNoMeetingLookup() {
		when(requests.findByRequesterIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of());
		when(requests.findByMentorIdOrderByCreatedAtDesc(zeynep.getId())).thenReturn(List.of());

		assertThat(service.appointments(zeynep.getId())).isEmpty();
		verify(meetings, never()).findByMentorshipRequestIdIn(any());
	}

	@Test
	void onlyAnOdtuStudentGetsIn() {
		when(peerMentoring.requireStudent(mehmet.getId())).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));

		assertThatThrownBy(() -> service.appointments(mehmet.getId())).isInstanceOf(ResponseStatusException.class);
		verify(requests, never()).findByRequesterIdOrderByCreatedAtDesc(any());
	}

	private static AppUser user(String name) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		return user;
	}

	private static MentorshipRequest request(AppUser requester, AppUser mentor, String supportArea, String summary) {
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setRequester(requester);
		request.setMentor(mentor);
		request.setSupportArea(supportArea);
		request.setSummary(summary);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		return request;
	}

	private static MentorshipRequest pending(AppUser requester, AppUser mentor, Instant picked, Instant sentAt) {
		MentorshipRequest request = request(requester, mentor, "CAREER_INTERNSHIP", "CV'me bakar mısın?");
		request.setStatus(MentorshipRequestStatus.PENDING);
		request.setCreatedAt(sentAt);
		request.setRequesterMessage(
				"Merhaba\n" + ProposedSlots.PREFERRED_LINE_PREFIX + MeetingSlotTimes.formatMachineSlot(picked));
		return request;
	}

	private static Meeting meeting(MentorshipRequest request, Instant at, int minutes, MeetingStatus status) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMentorshipRequest(request);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(minutes);
		meeting.setStatus(status);
		meeting.setMeetLink("https://meet.google.com/abc-defg-hij");
		return meeting;
	}
}
