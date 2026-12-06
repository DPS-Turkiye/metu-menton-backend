package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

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

	long countByProgramIdAndStatusIn(UUID programId, Collection<MentorshipRequestStatus> statuses);

	long countByProgramIdAndMentorIdAndStatusIn(UUID programId, UUID mentorId,
			Collection<MentorshipRequestStatus> statuses);

	long countByProgramIdAndRequesterIdAndStatusIn(UUID programId, UUID requesterId,
			Collection<MentorshipRequestStatus> statuses);

	/** The request's mentor, read without loading the request, so a later {@link #findForUpdate} reads it fresh. */
	@Query("select r.mentor.id from MentorshipRequest r where r.id = :id")
	Optional<UUID> findMentorIdById(@Param("id") UUID id);

	/** The request, row-locked until the transaction ends, so two people ending it at once are applied in turn. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from MentorshipRequest r where r.id = :id")
	Optional<MentorshipRequest> findForUpdate(@Param("id") UUID id);
}
