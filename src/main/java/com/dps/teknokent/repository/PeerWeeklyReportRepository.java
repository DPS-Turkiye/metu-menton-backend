package com.dps.teknokent.repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.domain.PeerReportStatus;
import com.dps.teknokent.entity.PeerWeeklyReport;

public interface PeerWeeklyReportRepository extends JpaRepository<PeerWeeklyReport, UUID> {

	Optional<PeerWeeklyReport> findByMentorIdAndWeekStart(UUID mentorId, LocalDate weekStart);

	List<PeerWeeklyReport> findByProgramIdInAndStatusInOrderBySubmittedAtAsc(Collection<UUID> programIds,
			Collection<PeerReportStatus> statuses);

	List<PeerWeeklyReport> findByStatusInOrderBySubmittedAtAsc(Collection<PeerReportStatus> statuses);

	long countByProgramIdAndStatusIn(UUID programId, Collection<PeerReportStatus> statuses);

	long countByProgramIdAndMentorIdAndStatusIn(UUID programId, UUID mentorId, Collection<PeerReportStatus> statuses);

	/** Each mentor's latest weekly report, sent or started. */
	@Query("select new com.dps.teknokent.repository.UserMoment(w.mentorId, max(coalesce(w.submittedAt, w.createdAt))) from PeerWeeklyReport w "
			+ "where w.mentorId in :userIds group by w.mentorId")
	List<UserMoment> lastReportOf(@Param("userIds") Collection<UUID> userIds);
}
