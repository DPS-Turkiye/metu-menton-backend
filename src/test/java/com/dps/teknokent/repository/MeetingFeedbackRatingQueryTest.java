package com.dps.teknokent.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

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
import com.dps.teknokent.dto.responses.MentorRatingResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.MeetingFeedbackRepository.MentorshipRating;
import com.dps.teknokent.service.MentorRatingService;

import jakarta.persistence.EntityManager;

@DataJpaTest
class MeetingFeedbackRatingQueryTest {

	@Autowired
	private MeetingFeedbackRepository feedbackRepository;
	@Autowired
	private EntityManager entityManager;

	private Organization organization;
	private AppUser mentor;
	private AppUser mentee;

	@BeforeEach
	void setUp() {
		organization = new Organization();
		organization.setName("Lumen");
		entityManager.persist(organization);
		mentor = user("rating-mentor@tekno.com", UserRole.MENTOR, null);
		mentee = user("rating-mentee@tekno.com", UserRole.MENTEE, organization);
		entityManager.flush();
	}

	@Test
	void averagesMenteeAnswersPerMentorshipAndIgnoresTheMentorsOwnFeedback() {
		MentorshipRequest first = request();
		MentorshipRequest second = request();
		feedback(meeting(first), mentee, List.of(5, 5, 4, 4));
		feedback(meeting(first), mentee, List.of(3, 3, 3, 3));
		feedback(meeting(second), mentee, List.of(2, 2, 2, 2));
		feedback(meeting(second), mentor, List.of(5, 5, 5, 5));
		entityManager.flush();
		entityManager.clear();

		Map<UUID, MentorshipRating> rows = feedbackRepository.ratingsByMentorship(mentor.getId()).stream()
				.collect(Collectors.toMap(MentorshipRating::getRequestId, row -> row));

		assertThat(rows).hasSize(2);
		assertThat(rows.get(first.getId()).getAverage()).isEqualTo(3.75);
		assertThat(rows.get(first.getId()).getFeedbackCount()).isEqualTo(2);
		assertThat(rows.get(second.getId()).getAverage()).isEqualTo(2.0);
		assertThat(rows.get(second.getId()).getFeedbackCount()).isEqualTo(1);
		assertThat(feedbackRepository.ratingsByMentorship(UUID.randomUUID())).isEmpty();
	}

	@Test
	void aMeetingPlannedWithoutAMentorshipRequestCountsTowardTheRatingWithNoRequestId() {
		MentorshipRequest request = request();
		feedback(meeting(request), mentee, List.of(4, 4, 4, 4));
		feedback(meeting(null), mentee, List.of(2, 2, 2, 2));
		entityManager.flush();
		entityManager.clear();

		assertThat(feedbackRepository.ratingsByMentorship(mentor.getId()))
				.extracting(MentorshipRating::getRequestId)
				.containsExactlyInAnyOrder(request.getId(), null);

		MentorRatingResponse rating = new MentorRatingService(feedbackRepository).rating(mentor.getId());
		assertThat(rating.average()).isEqualTo(3.0);
		assertThat(rating.feedbackCount()).isEqualTo(2);
		assertThat(rating.mentorships()).extracting(MentorRatingResponse.Mentorship::mentorshipRequestId)
				.containsExactly(request.getId());
	}

	// A peer mentor is a student with the MENTOR role; on a session they asked for, they are its mentee.
	@Test
	void theStudentWhoAskedForASessionIsItsMenteeWhateverTheirRole() {
		AppUser peerMentorStudent = user("peer-mentor-student@tekno.com", UserRole.MENTOR, null);
		MentorshipRequest request = request();
		request.setRequester(peerMentorStudent);
		Meeting meeting = meeting(request);
		feedback(meeting, peerMentorStudent, List.of(5, 5, 5, 5));
		feedback(meeting, mentor, List.of(1, 1, 1, 1));
		entityManager.flush();
		entityManager.clear();

		assertThat(feedbackRepository.findMenteeFeedbackByMentorId(mentor.getId()))
				.extracting(item -> item.getAuthor().getId()).containsExactly(peerMentorStudent.getId());
		assertThat(feedbackRepository.findMenteeFeedbackByMeetingIdIn(List.of(meeting.getId())))
				.extracting(item -> item.getAuthor().getId()).containsExactly(peerMentorStudent.getId());
		assertThat(feedbackRepository.ratingsByMentorship(mentor.getId()))
				.singleElement().extracting(MentorshipRating::getAverage).isEqualTo(5.0);
	}

	// Only the mentor and the team can leave feedback, so a teammate counts on the mentee side whatever their role.
	@Test
	void aTeammateWhoIsNotTheRequesterCountsWhateverTheirRole() {
		AppUser teammateWhoMentorsElsewhere = user("teammate-mentor@tekno.com", UserRole.MENTOR, organization);
		Meeting meeting = meeting(request());
		feedback(meeting, teammateWhoMentorsElsewhere, List.of(4, 4, 4, 4));
		entityManager.flush();
		entityManager.clear();

		assertThat(feedbackRepository.findMenteeFeedbackByMeetingIdIn(List.of(meeting.getId())))
				.extracting(item -> item.getAuthor().getId()).containsExactly(teammateWhoMentorsElsewhere.getId());
		assertThat(feedbackRepository.findMenteeFeedbackByMentorId(mentor.getId()))
				.extracting(item -> item.getAuthor().getId()).containsExactly(teammateWhoMentorsElsewhere.getId());
		assertThat(feedbackRepository.ratingsByMentorship(mentor.getId()))
				.singleElement().extracting(MentorshipRating::getAverage).isEqualTo(4.0);
	}

	// A student who also mentors peers keeps the MENTEE role; rating a session they mentored must not count as a
	// mentee's rating of themselves.
	@Test
	void aMentorsOwnRatingNeverCountsEvenWhenTheirRoleIsMentee() {
		AppUser studentMentor = user("student-mentor@tekno.com", UserRole.MENTEE, organization);
		MentorshipRequest request = request();
		request.setMentor(studentMentor);
		Meeting meeting = meeting(request);
		meeting.setMentor(studentMentor);
		feedback(meeting, studentMentor, List.of(5, 5, 5, 5));
		feedback(meeting, mentee, List.of(3, 3, 3, 3));
		Meeting withoutMentor = meeting(null);
		withoutMentor.setMentor(null);
		feedback(withoutMentor, mentee, List.of(4, 4, 4, 4));
		entityManager.flush();
		entityManager.clear();

		assertThat(feedbackRepository.findMenteeFeedbackByMentorId(studentMentor.getId()))
				.extracting(item -> item.getAuthor().getId()).containsExactly(mentee.getId());
		assertThat(feedbackRepository.ratingsByMentorship(studentMentor.getId()))
				.singleElement().extracting(MentorshipRating::getAverage).isEqualTo(3.0);
		// A meeting with no mentor keeps its mentee's feedback.
		assertThat(feedbackRepository.findMenteeFeedbackByMeetingIdIn(List.of(meeting.getId(), withoutMentor.getId())))
				.extracting(item -> item.getMeeting().getId())
				.containsExactlyInAnyOrder(meeting.getId(), withoutMentor.getId());
	}

	private AppUser user(String email, UserRole role, Organization organization) {
		AppUser user = new AppUser();
		user.setEmail(email);
		user.setFullName(email);
		user.setRole(role);
		user.setOrganization(organization);
		entityManager.persist(user);
		return user;
	}

	private MentorshipRequest request() {
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(mentee);
		request.setOrganization(organization);
		request.setMentor(mentor);
		request.setRequestedForName("Mentee");
		request.setSupportArea("Finans");
		request.setSummary("Finans");
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		request.setCreatedAt(Instant.parse("2026-09-01T10:00:00Z"));
		request.setUpdatedAt(Instant.parse("2026-09-01T10:00:00Z"));
		entityManager.persist(request);
		return request;
	}

	private Meeting meeting(MentorshipRequest request) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(organization);
		meeting.setMentor(mentor);
		meeting.setMentorshipRequest(request);
		meeting.setScheduledAt(Instant.parse("2026-09-10T10:00:00Z"));
		meeting.setDurationMinutes(45);
		meeting.setStatus(MeetingStatus.COMPLETED);
		meeting.setTranscribeRequested(false);
		entityManager.persist(meeting);
		return meeting;
	}

	private void feedback(Meeting meeting, AppUser author, List<Integer> ratings) {
		MeetingFeedback feedback = new MeetingFeedback();
		feedback.setMeeting(meeting);
		feedback.setAuthor(author);
		feedback.setCreatedAt(Instant.parse("2026-09-10T11:00:00Z"));
		feedback.setRatings(new java.util.ArrayList<>(ratings));
		entityManager.persist(feedback);
	}
}
