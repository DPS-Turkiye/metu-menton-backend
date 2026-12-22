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
import com.dps.teknokent.entity.PeerDailyReport;

public interface PeerDailyReportRepository extends JpaRepository<PeerDailyReport, UUID> {

	Optional<PeerDailyReport> findByMentorIdAndReportDate(UUID mentorId, LocalDate reportDate);

	List<PeerDailyReport> findByMentorIdAndReportDateBetween(UUID mentorId, LocalDate from, LocalDate to);

	List<PeerDailyReport> findByMentorIdAndStatusInOrderByReportDateDesc(UUID mentorId,
			Collection<PeerReportStatus> statuses);

	List<PeerDailyReport> findByProgramIdInAndStatusInOrderBySubmittedAtAsc(Collection<UUID> programIds,
			Collection<PeerReportStatus> statuses);

	List<PeerDailyReport> findByStatusInOrderBySubmittedAtAsc(Collection<PeerReportStatus> statuses);

	long countByProgramIdAndStatusIn(UUID programId, Collection<PeerReportStatus> statuses);

	long countByProgramIdAndMentorIdAndStatusIn(UUID programId, UUID mentorId, Collection<PeerReportStatus> statuses);

	/** Each mentor's latest daily report, sent or started. */
	@Query("select new com.dps.teknokent.repository.UserMoment(d.mentorId, max(coalesce(d.submittedAt, d.createdAt))) from PeerDailyReport d "
			+ "where d.mentorId in :userIds group by d.mentorId")
	List<UserMoment> lastReportOf(@Param("userIds") Collection<UUID> userIds);
}
