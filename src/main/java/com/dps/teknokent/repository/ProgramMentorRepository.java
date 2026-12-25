package com.dps.teknokent.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.entity.ProgramMentor;

import jakarta.persistence.LockModeType;

public interface ProgramMentorRepository extends JpaRepository<ProgramMentor, UUID> {
	List<ProgramMentor> findByProgramIdOrderByCreatedAtAsc(UUID programId);

	long countByProgramIdAndStatusAndInvitedBy(
			UUID programId,
			ProgramMentorStatus status,
			ProgramMentorInvitedBy invitedBy);

	Optional<ProgramMentor> findByProgramIdAndMentorId(UUID programId, UUID mentorId);

	/** The row locked until the transaction ends, so two admins cannot remove the same mentor at once. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select pm from ProgramMentor pm where pm.programId = :programId and pm.mentorId = :mentorId")
	Optional<ProgramMentor> findByProgramIdAndMentorIdForUpdate(
			@Param("programId") UUID programId,
			@Param("mentorId") UUID mentorId);

	List<ProgramMentor> findByMentorIdAndStatusAndInvitedByOrderByCreatedAtDesc(
			UUID mentorId,
			ProgramMentorStatus status,
			ProgramMentorInvitedBy invitedBy);

	List<ProgramMentor> findByMentorIdOrderByCreatedAtAsc(UUID mentorId);

	List<ProgramMentor> findByProgramIdInAndStatusAndInvitedBy(
			Collection<UUID> programIds,
			ProgramMentorStatus status,
			ProgramMentorInvitedBy invitedBy);

	boolean existsByMentorIdAndProgramIdNotAndStatusIn(
			UUID mentorId,
			UUID programId,
			Collection<ProgramMentorStatus> statuses);

	List<ProgramMentor> findByMentorIdAndStatusOrderByCreatedAtDesc(
			UUID mentorId,
			ProgramMentorStatus status);

	@Query("""
			SELECT COUNT(pm)
			FROM ProgramMentor pm, ProgramStartup ps
			WHERE pm.programId = ps.programId
				AND pm.mentorId = :mentorId
				AND ps.organizationId = :organizationId
				AND pm.status = :status
			""")
	long countAcceptedForOrganization(
			@Param("mentorId") UUID mentorId,
			@Param("organizationId") UUID organizationId,
			@Param("status") ProgramMentorStatus status);

	@Query("""
			SELECT pm.mentorId AS mentorId, p.id AS programId, p.name AS programName,
				p.status AS programStatus, pm.role AS role
			FROM ProgramMentor pm, Program p
			WHERE p.id = pm.programId AND pm.mentorId IN :mentorIds AND pm.status = :status
			ORDER BY p.name
			""")
	List<MentorProgramName> findProgramNamesByMentorIds(
			@Param("mentorIds") Collection<UUID> mentorIds,
			@Param("status") ProgramMentorStatus status);

	List<ProgramMentor> findByProgramIdIn(Collection<UUID> programIds);

	List<ProgramMentor> findByProgramIdInOrderByCreatedAtAsc(Collection<UUID> programIds);
}
