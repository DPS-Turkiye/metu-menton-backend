package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.entity.MentorshipRequest;

import jakarta.persistence.LockModeType;

public interface MentorshipRequestRepository extends JpaRepository<MentorshipRequest, UUID> {

	List<MentorshipRequest> findByStatusInOrderByCreatedAtDesc(Collection<MentorshipRequestStatus> statuses);

	List<MentorshipRequest> findByRequesterIdOrderByCreatedAtDesc(UUID requesterId);

	List<MentorshipRequest> findByOrganizationIdOrderByCreatedAtDesc(UUID organizationId);

	List<MentorshipRequest> findByMentorIdOrderByCreatedAtDesc(UUID mentorId);

	List<MentorshipRequest> findByMentorIdAndStatusIn(UUID mentorId, Collection<MentorshipRequestStatus> statuses);

	List<MentorshipRequest> findByMentorIdInAndStatusInAndCreatedAtAfter(Collection<UUID> mentorIds,
			Collection<MentorshipRequestStatus> statuses, Instant createdAfter);

	/**
	 * The requests sent to a mentor from inside one program that are in one of {@code statuses}, newest first.
	 * The rows are locked until the transaction ends, and a row whose status changed while this waited for the
	 * lock is left out, so an answer given at the same moment is not overwritten.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("""
			select r from MentorshipRequest r
			where r.mentor.id = :mentorId and r.program.id = :programId and r.status in :statuses
			order by r.createdAt desc
			""")
	List<MentorshipRequest> findByMentorAndProgramForUpdate(
			@Param("mentorId") UUID mentorId,
			@Param("programId") UUID programId,
			@Param("statuses") Collection<MentorshipRequestStatus> statuses);

	Optional<MentorshipRequest> findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
			UUID mentorId,
			UUID organizationId,
			MentorshipRequestStatus status);

	boolean existsByMentorIdAndOrganizationId(UUID mentorId, UUID organizationId);

	boolean existsByMentorIdAndOrganizationIdAndStatusIn(
			UUID mentorId,
			UUID organizationId,
			Collection<MentorshipRequestStatus> statuses);

	List<MentorshipRequest> findByOrganizationIdInAndStatus(
			Collection<UUID> organizationIds,
			MentorshipRequestStatus status);

	@Query("""
			select request.program.id as programId, count(request) as total from MentorshipRequest request
			where request.program.id in :programIds and request.status in :statuses
			group by request.program.id""")
	List<ProgramTally> countByProgramIdInAndStatusIn(@Param("programIds") Collection<UUID> programIds,
			@Param("statuses") Collection<MentorshipRequestStatus> statuses);

	@Query("""
			select request.mentor.id as mentorId, count(request) as total from MentorshipRequest request
			where request.mentor.id in :mentorIds and request.status in :statuses
			group by request.mentor.id""")
	List<MentorCount> countByMentorIdInAndStatusIn(@Param("mentorIds") Collection<UUID> mentorIds,
			@Param("statuses") Collection<MentorshipRequestStatus> statuses);

	/**
	 * Accepted requests for one of these support areas (the peer categories' codes), by mentor. A finished semester's
	 * matches stay accepted for reading, so they are left out.
	 */
	@Query("""
			select request.mentor.id as mentorId, count(request) as total from MentorshipRequest request
			left join request.program program
			where request.mentor.id in :mentorIds
			and request.status = com.dps.teknokent.domain.MentorshipRequestStatus.ACCEPTED
			and request.supportArea in :supportAreas
			and (program is null or program.status <> com.dps.teknokent.domain.ProgramStatus.COMPLETED)
			group by request.mentor.id""")
	List<MentorCount> countRunningMatchesByMentor(@Param("mentorIds") Collection<UUID> mentorIds,
			@Param("supportAreas") Collection<String> supportAreas);

	/** All requests made inside one program with requester, mentor and organization loaded, for program statistics. */
	@EntityGraph(attributePaths = { "requester", "mentor", "organization" })
	List<MentorshipRequest> findByProgramId(UUID programId);

	/** The teams with a request made inside the program, students' personal teams included. */
	@Query("""
			select distinct request.organization.id from MentorshipRequest request
			where request.program.id = :programId""")
	List<UUID> findTeamIdsWithRequestIn(@Param("programId") UUID programId);

	/** The requests of these programs in these statuses, with what a coordinator's peer-match row names. */
	@EntityGraph(attributePaths = { "requester", "mentor", "program" })
	List<MentorshipRequest> findByProgramIdInAndStatusIn(Collection<UUID> programIds,
			Collection<MentorshipRequestStatus> statuses);

	long countByProgramIdAndStatusIn(UUID programId, Collection<MentorshipRequestStatus> statuses);

	long countByProgramIdAndMentorIdAndStatusIn(UUID programId, UUID mentorId,
			Collection<MentorshipRequestStatus> statuses);

	long countByProgramIdAndRequesterIdAndStatusIn(UUID programId, UUID requesterId,
			Collection<MentorshipRequestStatus> statuses);

	/** A program's requests in one status for one of these support areas; the two below are one person's of them. */
	long countByProgramIdAndStatusAndSupportAreaIn(UUID programId, MentorshipRequestStatus status,
			Collection<String> supportAreas);

	long countByProgramIdAndMentorIdAndStatusAndSupportAreaIn(UUID programId, UUID mentorId,
			MentorshipRequestStatus status, Collection<String> supportAreas);

	long countByProgramIdAndRequesterIdAndStatusAndSupportAreaIn(UUID programId, UUID requesterId,
			MentorshipRequestStatus status, Collection<String> supportAreas);

	/** Who a request is between and where it stands, read without loading it: a later lock then reads it fresh. */
	interface Parties {
		UUID getMentorId();

		UUID getRequesterId();

		String getSupportArea();

		MentorshipRequestStatus getStatus();
	}

	@Query("""
			select r.mentor.id as mentorId, r.requester.id as requesterId, r.supportArea as supportArea,
			r.status as status
			from MentorshipRequest r where r.id = :id
			""")
	Optional<Parties> findPartiesById(@Param("id") UUID id);

	@Query("select r.status from MentorshipRequest r where r.id = :id")
	Optional<MentorshipRequestStatus> findStatusById(@Param("id") UUID id);

	/** The request, row-locked until the transaction ends, so two people ending it at once are applied in turn. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from MentorshipRequest r where r.id = :id")
	Optional<MentorshipRequest> findForUpdate(@Param("id") UUID id);

	/** Each account's latest request. */
	@Query("select new com.dps.teknokent.repository.UserMoment(r.requester.id, max(r.createdAt)) from MentorshipRequest r "
			+ "where r.requester.id in :userIds group by r.requester.id")
	List<UserMoment> lastRequestOf(@Param("userIds") Collection<UUID> userIds);

	/** Who sent a request in the program in [from, until); a coordinator's hand match was not sent by the student. */
	@Query("""
			select distinct request.requester.id from MentorshipRequest request
			where request.program.id = :programId and request.matchedBy is null
			and request.createdAt >= :from and request.createdAt < :until""")
	List<UUID> findRequesterIdsWhoAskedIn(@Param("programId") UUID programId, @Param("from") Instant from,
			@Param("until") Instant until);
}
