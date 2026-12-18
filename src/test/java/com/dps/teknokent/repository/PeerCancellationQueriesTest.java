package com.dps.teknokent.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;

import jakarta.persistence.EntityManager;

/** The queries ending a peer mentoring relies on, against a real schema. */
@DataJpaTest
class PeerCancellationQueriesTest {

	@Autowired
	private MentorshipRequestRepository requests;

	@Autowired
	private MeetingRepository meetings;

	@Autowired
	private EntityManager entityManager;

	private AppUser mentor;
	private AppUser mentee;
	private Organization team;
	private MentorshipRequest request;

	@BeforeEach
	void setUp() {
		team = new Organization();
		team.setName("Kişisel");
		entityManager.persist(team);
		mentor = person("peer-mentor@metu.test", UserRole.MENTOR);
		mentee = person("peer-mentee@metu.test", UserRole.MENTEE);
		request = new MentorshipRequest();
		request.setRequester(mentee);
		request.setOrganization(team);
		request.setMentor(mentor);
		request.setRequestedForName("Mentee");
		request.setSupportArea("CAREER_INTERNSHIP");
		request.setSummary("CV");
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		entityManager.persist(request);
		entityManager.flush();
	}

	@Test
	void readsWhoARequestIsBetweenWithoutLoadingIt() {
		entityManager.clear();

		MentorshipRequestRepository.Parties parties = requests.findPartiesById(request.getId()).orElseThrow();

		assertThat(parties.getMentorId()).isEqualTo(mentor.getId());
		assertThat(parties.getRequesterId()).isEqualTo(mentee.getId());
		assertThat(parties.getSupportArea()).isEqualTo("CAREER_INTERNSHIP");
		assertThat(parties.getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		assertThat(requests.findStatusById(request.getId())).contains(MentorshipRequestStatus.ACCEPTED);
		assertThat(requests.findPartiesById(UUID.randomUUID())).isEmpty();
	}

	@Test
	void anEndedMentoringKeepsWhoEndedItWhenAndWhy() {
		Instant at = Instant.parse("2026-12-06T19:00:00Z");
		requests.findForUpdate(request.getId()).orElseThrow().cancel(mentee, " Staj buldum ", at);
		entityManager.flush();
		entityManager.clear();

		MentorshipRequest stored = requests.findById(request.getId()).orElseThrow();
		assertThat(stored.getStatus()).isEqualTo(MentorshipRequestStatus.CANCELLED);
		assertThat(stored.getCancelledBy().getId()).isEqualTo(mentee.getId());
		assertThat(stored.getCancelledAt()).isEqualTo(at);
		assertThat(stored.getCancelReason()).isEqualTo("Staj buldum");
	}

	@Test
	void locksEveryMeetingOfTheRequest() {
		List<Meeting> booked = List.of(meeting("2026-12-12T11:00:00Z", MeetingStatus.SCHEDULED),
				meeting("2026-12-05T11:00:00Z", MeetingStatus.COMPLETED),
				meeting("2026-12-19T11:00:00Z", MeetingStatus.SCHEDULED));
		entityManager.flush();
		entityManager.clear();

		assertThat(meetings.findAllByMentorshipRequestIdForUpdate(request.getId()))
				.extracting(Meeting::getId)
				.containsExactlyInAnyOrderElementsOf(booked.stream().map(Meeting::getId).toList());
	}

	@Test
	void aBotIsNotMarkedSentToASessionCancelledMeanwhile() {
		Meeting cancelled = meeting("2026-12-12T11:00:00Z", MeetingStatus.CANCELLED);
		Meeting planned = meeting("2026-12-12T11:00:00Z", MeetingStatus.SCHEDULED);
		entityManager.flush();

		int marked = meetings.markBotDispatched(List.of(cancelled.getId(), planned.getId()),
				Instant.parse("2026-12-12T10:57:00Z"));
		entityManager.clear();

		assertThat(marked).isEqualTo(1);
		assertThat(meetings.findById(cancelled.getId()).orElseThrow().getBotDispatchedAt()).isNull();
		assertThat(meetings.findById(planned.getId()).orElseThrow().getBotDispatchedAt()).isNotNull();
	}

	@Test
	void aRequestsSessionsLeaveOutTheCancelledOnesOldestFirst() {
		Meeting cancelled = meeting("2026-12-12T11:00:00Z", MeetingStatus.CANCELLED);
		entityManager.flush();
		entityManager.clear();
		assertThat(meetings.findNotCancelledByMentorshipRequestId(request.getId())).isEmpty();
		assertThat(meetings.existsByMentorshipRequestIdAndStatusNot(request.getId(), MeetingStatus.CANCELLED))
				.isFalse();

		Meeting next = meeting("2026-12-21T11:00:00Z", MeetingStatus.SCHEDULED);
		Meeting rebooked = meeting("2026-12-14T11:00:00Z", MeetingStatus.SCHEDULED);
		entityManager.flush();
		entityManager.clear();

		assertThat(meetings.findNotCancelledByMentorshipRequestId(request.getId())).extracting(Meeting::getId)
				.containsExactly(rebooked.getId(), next.getId());
		assertThat(meetings.existsByMentorshipRequestIdAndStatusNot(request.getId(), MeetingStatus.CANCELLED))
				.isTrue();
		assertThat(meetings.findById(cancelled.getId())).isPresent();
	}

	@Test
	void readsWhoASessionIsBetweenWithoutLoadingIt() {
		Meeting session = meeting("2026-12-12T11:00:00Z", MeetingStatus.SCHEDULED);
		entityManager.flush();
		entityManager.clear();

		MentorshipRequestRepository.Parties parties = meetings.findPartiesByMeetingId(session.getId()).orElseThrow();

		assertThat(parties.getMentorId()).isEqualTo(mentor.getId());
		assertThat(parties.getRequesterId()).isEqualTo(mentee.getId());
		assertThat(parties.getSupportArea()).isEqualTo("CAREER_INTERNSHIP");
		assertThat(meetings.findPartiesByMeetingId(UUID.randomUUID())).isEmpty();
	}

	private Meeting meeting(String startsAt, MeetingStatus status) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(team);
		meeting.setMentor(mentor);
		meeting.setMentorshipRequest(request);
		meeting.setScheduledAt(Instant.parse(startsAt));
		meeting.setDurationMinutes(45);
		meeting.setStatus(status);
		meeting.setTranscribeRequested(true);
		entityManager.persist(meeting);
		return meeting;
	}

	private AppUser person(String email, UserRole role) {
		AppUser user = new AppUser();
		user.setEmail(email);
		user.setFullName(email);
		user.setRole(role);
		entityManager.persist(user);
		return user;
	}
}
