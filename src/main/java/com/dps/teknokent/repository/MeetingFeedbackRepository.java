package com.dps.teknokent.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.entity.MeetingFeedback;

public interface MeetingFeedbackRepository extends JpaRepository<MeetingFeedback, UUID> {

	/** One mentorship's share of a mentor's rating: every 1–5 answer mentees gave on its meetings. */
	interface MentorshipRating {
		/** None for meetings planned without a mentorship request (meeting.mentorship_request_id is optional). */
		@Nullable
		UUID getRequestId();

		/** The request's support area; a peer category's text marks a peer request. */
		@Nullable
		String getSupportArea();

		Double getAverage();

		Long getFeedbackCount();
	}

	@Query("""
			select req.id as requestId, req.supportArea as supportArea, avg(r) as average,
			       count(distinct f.id) as feedbackCount
			from MeetingFeedback f join f.meeting m left join m.mentorshipRequest req join f.ratings r
			where m.mentor.id = :mentorId
			  and f.author.id <> m.mentor.id
			  and (f.author.role = com.dps.teknokent.domain.UserRole.MENTEE or f.author = req.requester)
			group by req.id, req.supportArea
			""")
	List<MentorshipRating> ratingsByMentorship(@Param("mentorId") UUID mentorId);

	Optional<MeetingFeedback> findByMeetingIdAndAuthorId(UUID meetingId, UUID authorId);

	List<MeetingFeedback> findByMeetingIdInAndAuthorId(Collection<UUID> meetingIds, UUID authorId);

	/**
	 * The mentees' feedback on these meetings. A peer mentor is a student with the MENTOR role, and on their own
	 * request they are the mentee, so who asked for the session counts as its mentee too, whatever their role. The
	 * session's own mentor never counts, even when their role is MENTEE (a student who also mentors peers).
	 */
	@Query("""
			select f from MeetingFeedback f join f.meeting m left join m.mentorshipRequest req
			where m.id in :meetingIds
			  and (m.mentor is null or f.author.id <> m.mentor.id)
			  and (f.author.role = com.dps.teknokent.domain.UserRole.MENTEE or f.author = req.requester)
			""")
	List<MeetingFeedback> findMenteeFeedbackByMeetingIdIn(@Param("meetingIds") Collection<UUID> meetingIds);

	/** One page of every side's feedback on these meetings, with the people and team a report row shows. */
	@EntityGraph(attributePaths = { "author", "meeting", "meeting.mentor", "meeting.organization" })
	Page<MeetingFeedback> findByMeetingIdIn(Collection<UUID> meetingIds, Pageable pageable);

	@EntityGraph(attributePaths = { "meeting", "author" })
	List<MeetingFeedback> findByMeetingIdIn(Collection<UUID> meetingIds);

	/**
	 * Mentee feedback on a mentor's meetings, for the {@code WELL_RATED} badge (same answers as "Memnuniyet"). Who
	 * asked for a peer session is its mentee even when they hold the MENTOR role.
	 */
	@Query("""
			select f from MeetingFeedback f join f.meeting m left join m.mentorshipRequest req
			where m.mentor.id = :mentorId
			  and f.author.id <> m.mentor.id
			  and (f.author.role = com.dps.teknokent.domain.UserRole.MENTEE or f.author = req.requester)
			""")
	List<MeetingFeedback> findMenteeFeedbackByMentorId(@Param("mentorId") UUID mentorId);

	List<MeetingFeedback> findByAuthorId(UUID authorId);

	@Query("select distinct f.author.id from MeetingFeedback f")
	List<UUID> findAuthorIds();

	@Query("select distinct f.meeting.mentor.id from MeetingFeedback f where f.meeting.mentor is not null")
	List<UUID> findRatedMentorIds();
}
