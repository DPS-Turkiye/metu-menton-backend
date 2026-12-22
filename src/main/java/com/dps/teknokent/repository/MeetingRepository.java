package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.entity.Meeting;

import jakarta.persistence.LockModeType;

public interface MeetingRepository extends JpaRepository<Meeting, UUID> {

	// The request is read for every meeting to tell which program it was held in (ProgramActivity).
	@EntityGraph(attributePaths = "mentorshipRequest")
	List<Meeting> findAllByOrderByScheduledAtDesc();

	List<Meeting> findByOrganizationIdOrderByScheduledAtDesc(UUID organizationId);

	List<Meeting> findByMentorIdOrderByScheduledAtDesc(UUID mentorId);

	List<Meeting> findByMentorIdAndOrganizationIdOrderByScheduledAtDesc(UUID mentorId, UUID organizationId);

	long countByOrganizationIdAndStatusAndScheduledAtAfter(UUID organizationId, MeetingStatus status,
			Instant threshold);

	/**
	 * A request's sessions that are not cancelled, oldest first. A peer match books many over time, one ahead at a
	 * time ({@link Meeting#upcomingAmong}).
	 */
	@Query("select m from Meeting m where m.mentorshipRequest.id = :requestId"
			+ " and m.status <> com.dps.teknokent.domain.MeetingStatus.CANCELLED order by m.scheduledAt, m.id")
	List<Meeting> findNotCancelledByMentorshipRequestId(@Param("requestId") UUID mentorshipRequestId);

	boolean existsByMentorshipRequestIdAndStatusNot(UUID mentorshipRequestId, MeetingStatus status);

	List<Meeting> findByMentorshipRequestIdIn(Collection<UUID> mentorshipRequestIds);

	/** The meetings booked on requests the user mentors, in [from, to): the peer-mentor reports' calendar. */
	List<Meeting> findByMentorshipRequest_Mentor_IdAndScheduledAtGreaterThanEqualAndScheduledAtLessThanOrderByScheduledAtAsc(
			UUID mentorId, Instant from, Instant to);

	/** Every meeting between one mentor and one mentee, oldest first (meeting numbers, the previous meeting). */
	List<Meeting> findByMentorshipRequest_Mentor_IdAndMentorshipRequest_Requester_IdOrderByScheduledAtAsc(
			UUID mentorId, UUID requesterId);

	boolean existsByMentorIdAndScheduledAtAndStatus(UUID mentorId, Instant scheduledAt, MeetingStatus status);

	/** These people's meetings as the mentor in one status, starting in [from, to). */
	List<Meeting> findByMentorIdInAndStatusAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(
			Collection<UUID> mentorIds, MeetingStatus status, Instant from, Instant to);

	/** These teams' meetings (a student's personal team: their sessions as the mentee) in one status, in [from, to). */
	List<Meeting> findByOrganizationIdInAndStatusAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(
			Collection<UUID> organizationIds, MeetingStatus status, Instant from, Instant to);

	boolean existsByIdAndOrganizationId(UUID id, UUID organizationId);

	List<Meeting> findByMeetLinkAndScheduledAt(String meetLink, Instant scheduledAt);

	List<Meeting> findByMentorIdAndScheduledAt(UUID mentorId, Instant scheduledAt);

	List<Meeting> findByMeetLinkContainingIgnoreCase(String meetLinkFragment);

	/**
	 * Row-locked, in id order so two closes of one room can't deadlock: the bot's close writes whole rows, so it must
	 * not write back a consent, stop or deletion that a person saved after these were read.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	List<Meeting> findByStatusAndMeetLinkContainingIgnoreCaseOrderByIdAsc(MeetingStatus status,
			String meetLinkFragment);

	/** Meetings on a Meet code around a time, for telling whether a session has its room to itself. */
	List<Meeting> findByMeetLinkContainingIgnoreCaseAndStatusNotAndScheduledAtBetween(String meetLinkFragment,
			MeetingStatus status, Instant from, Instant to);

	Optional<Meeting> findByMentorIdAndOrganizationIdAndScheduledAt(
			UUID mentorId, UUID organizationId, Instant scheduledAt);

	List<Meeting> findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
			MeetingStatus status, Instant from, Instant until);

	List<Meeting> findByTranscribeRequestedTrueAndBotDispatchedAtIsNotNullAndStatus(MeetingStatus status);

	// Guarded updates: the dispatcher calls Vexa with no transaction open, so the rows may have changed meanwhile.
	@Transactional
	@Modifying
	@Query("""
			update Meeting m set m.botDispatchedAt = :at, m.updatedAt = :at
			where m.id in :ids and m.botDispatchedAt is null
			and m.status = com.dps.teknokent.domain.MeetingStatus.SCHEDULED""")
	int markBotDispatched(@Param("ids") Collection<UUID> ids, @Param("at") Instant at);

	@Transactional
	@Modifying
	@Query("""
			update Meeting m set m.botDispatchedAt = :at, m.updatedAt = :at,
			m.status = com.dps.teknokent.domain.MeetingStatus.COMPLETED
			where m.id in :ids and m.status = com.dps.teknokent.domain.MeetingStatus.SCHEDULED""")
	int markEndedAtProvider(@Param("ids") Collection<UUID> ids, @Param("at") Instant at);

	List<Meeting> findByTranscribeRequestedTrueAndStatusAndScheduledAtBetween(
			MeetingStatus status, Instant from, Instant to);

	@EntityGraph(attributePaths = "mentorshipRequest")
	List<Meeting> findByOrganizationIdInOrderByScheduledAtDesc(Collection<UUID> organizationIds);

	/** All meetings of these teams with mentor, requester and organization loaded, for per-participant statistics. */
	@EntityGraph(attributePaths = { "mentorshipRequest", "mentorshipRequest.requester", "mentor", "organization" })
	List<Meeting> findWithParticipantsByOrganizationIdIn(Collection<UUID> organizationIds);

	/** Meetings the mentor confirmed as held, starting in [from, until). */
	@EntityGraph(attributePaths = "mentorshipRequest")
	List<Meeting> findByOrganizationIdInAndHeldConfirmedAtIsNotNullAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(
			Collection<UUID> organizationIds, Instant from, Instant until);

	/** Meetings in this status starting in [from, to), latest first, with what a report row names. */
	@EntityGraph(attributePaths = { "mentorshipRequest", "mentorshipRequest.requester", "mentor", "cancelledBy",
			"organization" })
	List<Meeting> findByOrganizationIdInAndStatusAndScheduledAtGreaterThanEqualAndScheduledAtLessThanOrderByScheduledAtDesc(
			Collection<UUID> organizationIds, MeetingStatus status, Instant from, Instant to);

	/** Meetings starting in [from, to) whatever their status, latest first, with what a session row names. */
	@EntityGraph(attributePaths = { "mentorshipRequest", "mentorshipRequest.requester", "mentor", "organization" })
	List<Meeting> findByOrganizationIdInAndScheduledAtGreaterThanEqualAndScheduledAtLessThanOrderByScheduledAtDesc(
			Collection<UUID> organizationIds, Instant from, Instant to);

	List<Meeting> findByStatusAndReminderSentAtIsNullAndScheduledAtBetween(
			MeetingStatus status, Instant from, Instant until);

	/** A mentor's sessions confirmed as held, for their achievement badges. */
	List<Meeting> findByMentorIdAndHeldConfirmedAtIsNotNull(UUID mentorId);

	@Query("select distinct m.mentor.id from Meeting m where m.heldConfirmedAt is not null and m.mentor is not null")
	List<UUID> findMentorIdsWithHeldMeetings();

	/** An upcoming meeting that has no link yet. */
	interface MissingLink {
		UUID getId();

		UUID getMentorId();

		Instant getScheduledAt();
	}

	/**
	 * Planned meetings with a mentor, neither asked for face to face nor given a place, made before
	 * {@code madeBefore}; soonest first. A guest copy still planned at its original's start is the same session: it
	 * comes with the original's mentor, so it lands in the original's room, and is left out when the original is
	 * face to face.
	 */
	@Query("""
			select m.id as id, m.scheduledAt as scheduledAt,
			case when sameSession.id is not null and originalMentor.id is not null then originalMentor.id
			else mentor.id end as mentorId
			from Meeting m join m.mentor mentor left join m.mentorshipRequest r
			left join m.copyOf sameSession on sameSession.status = com.dps.teknokent.domain.MeetingStatus.SCHEDULED
			and sameSession.scheduledAt = m.scheduledAt
			left join sameSession.mentor originalMentor left join sameSession.mentorshipRequest originalRequest
			where m.status = com.dps.teknokent.domain.MeetingStatus.SCHEDULED
			and m.scheduledAt > :now and m.createdAt <= :madeBefore
			and (m.meetLink is null or m.meetLink = '') and m.place is null
			and (r is null or r.meetingMode <> com.dps.teknokent.domain.MeetingMode.IN_PERSON)
			and (sameSession is null or (sameSession.place is null and (originalRequest is null
			or originalRequest.meetingMode <> com.dps.teknokent.domain.MeetingMode.IN_PERSON)))
			order by m.scheduledAt, m.id
			""")
	List<MissingLink> findUpcomingWithoutLink(
			@Param("now") Instant now, @Param("madeBefore") Instant madeBefore, Limit limit);

	/**
	 * Links already in a mentor's room at a start, oldest first: the mentor's own meetings there, and guest copies of
	 * them still at that start, so a copy linked first gives its link to the original.
	 */
	@Query("""
			select m.meetLink from Meeting m left join m.mentor mentor left join m.copyOf original
			left join original.mentor originalMentor
			where m.scheduledAt = :at and m.status <> com.dps.teknokent.domain.MeetingStatus.CANCELLED
			and m.meetLink is not null and m.meetLink <> ''
			and (mentor.id = :mentorId or (originalMentor.id = :mentorId and original.scheduledAt = :at
			and original.status = com.dps.teknokent.domain.MeetingStatus.SCHEDULED))
			order by m.createdAt, m.id
			""")
	List<String> findLinksInRoom(@Param("mentorId") UUID mentorId, @Param("at") Instant at);

	/** Never replaces a link someone entered meanwhile. */
	@Transactional
	@Modifying
	@Query("""
			update Meeting m set m.meetLink = :link, m.updatedAt = :at
			where m.id in :ids and (m.meetLink is null or m.meetLink = '')
			and m.status = com.dps.teknokent.domain.MeetingStatus.SCHEDULED""")
	int setMissingLink(@Param("ids") Collection<UUID> ids, @Param("link") String link, @Param("at") Instant at);

	/** The meeting, row-locked until the transaction ends, so two people changing it at once are applied in turn. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select m from Meeting m where m.id = :id")
	Optional<Meeting> findForUpdate(@Param("id") UUID id);

	/**
	 * The request a meeting belongs to, read without a lock and without loading the meeting, so a caller can lock the
	 * request before the meeting (the order ending a mentorship and V156's trigger take them).
	 */
	@Query("select m.mentorshipRequest.id from Meeting m where m.id = :id and m.mentorshipRequest is not null")
	Optional<UUID> findMentorshipRequestIdById(@Param("id") UUID id);

	/** The meetings with these ids, row-locked in id order like a room's close. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select m from Meeting m where m.id in :ids order by m.id")
	List<Meeting> findAllForUpdate(@Param("ids") Collection<UUID> ids);

	/** The meetings whose transcript is due to be asked for again, row-locked in id order. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select m from Meeting m where m.transcriptRetryAt <= :now order by m.id")
	List<Meeting> findTranscriptRetriesDue(@Param("now") Instant now);

	/** Who a meeting's request is between, read without a lock so a stranger's call takes none. */
	@Query("select r.mentor.id as mentorId, r.requester.id as requesterId, r.supportArea as supportArea,"
			+ " r.status as status from Meeting m join m.mentorshipRequest r where m.id = :meetingId")
	Optional<MentorshipRequestRepository.Parties> findPartiesByMeetingId(@Param("meetingId") UUID meetingId);

	/** Every meeting of a request, row-locked like {@link #findForUpdate}, in id order so two callers lock alike. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select m from Meeting m where m.mentorshipRequest.id = :requestId order by m.id")
	List<Meeting> findAllByMentorshipRequestIdForUpdate(@Param("requestId") UUID requestId);

	/** Each account's latest peer session that took place as the mentee: started, not cancelled, not a no-show. */
	@Query("select new com.dps.teknokent.repository.UserMoment(r.requester.id, max(m.scheduledAt)) from Meeting m join m.mentorshipRequest r "
			+ "where r.requester.id in :userIds and m.scheduledAt <= :now and m.status <> :cancelled "
			+ "and m.noShowAt is null group by r.requester.id")
	List<UserMoment> lastSessionAsMenteeOf(@Param("userIds") Collection<UUID> userIds, @Param("now") Instant now,
			@Param("cancelled") MeetingStatus cancelled);

	/** As {@link #lastSessionAsMenteeOf}, as the peer mentor. */
	@Query("select new com.dps.teknokent.repository.UserMoment(r.mentor.id, max(m.scheduledAt)) from Meeting m join m.mentorshipRequest r "
			+ "where r.mentor.id in :userIds and m.scheduledAt <= :now and m.status <> :cancelled "
			+ "and m.noShowAt is null group by r.mentor.id")
	List<UserMoment> lastSessionAsMentorOf(@Param("userIds") Collection<UUID> userIds, @Param("now") Instant now,
			@Param("cancelled") MeetingStatus cancelled);

	/** The peer sessions of the programs marked "Gelmedi" since {@code since}, with their match and its people. */
	@Query("select m from Meeting m join fetch m.mentorshipRequest r join fetch r.requester join fetch r.mentor "
			+ "where r.program.id in :programIds and m.noShowAt >= :since and m.status <> :cancelled")
	List<Meeting> findNoShowsSince(@Param("programIds") Collection<UUID> programIds, @Param("since") Instant since,
			@Param("cancelled") MeetingStatus cancelled);
}
