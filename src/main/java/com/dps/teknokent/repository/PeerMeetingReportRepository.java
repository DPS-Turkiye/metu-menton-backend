package com.dps.teknokent.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.domain.PeerReportStatus;
import com.dps.teknokent.entity.PeerMeetingReport;

public interface PeerMeetingReportRepository extends JpaRepository<PeerMeetingReport, UUID> {

	Optional<PeerMeetingReport> findByMeetingIdAndMenteeId(UUID meetingId, UUID menteeId);

	List<PeerMeetingReport> findByMentorIdAndMeetingIdIn(UUID mentorId, Collection<UUID> meetingIds);

	List<PeerMeetingReport> findByProgramIdInAndStatusInOrderBySubmittedAtAsc(Collection<UUID> programIds,
			Collection<PeerReportStatus> statuses);

	List<PeerMeetingReport> findByStatusInOrderBySubmittedAtAsc(Collection<PeerReportStatus> statuses);

	/**
	 * The reports in {@code statuses} that still need sending. A no-show's report needs none and can't be sent, so
	 * it is left out; it is kept, though, so undoing the mark brings the draft back.
	 */
	@Query("""
			select count(r) from PeerMeetingReport r
			where r.programId = :programId and r.status in :statuses
			and not exists (select 1 from Meeting m where m.id = r.meetingId and m.noShowAt is not null)
			""")
	long countUnsentByProgramId(@Param("programId") UUID programId,
			@Param("statuses") Collection<PeerReportStatus> statuses);

	/** {@link #countUnsentByProgramId} for one mentor. */
	@Query("""
			select count(r) from PeerMeetingReport r
			where r.programId = :programId and r.mentorId = :mentorId and r.status in :statuses
			and not exists (select 1 from Meeting m where m.id = r.meetingId and m.noShowAt is not null)
			""")
	long countUnsentByProgramIdAndMentorId(@Param("programId") UUID programId, @Param("mentorId") UUID mentorId,
			@Param("statuses") Collection<PeerReportStatus> statuses);

	List<PeerMeetingReport> findByMeetingIdIn(Collection<UUID> meetingIds);

	/** Each mentor's latest meeting report, sent or started. */
	@Query("select new com.dps.teknokent.repository.UserMoment(p.mentorId, max(coalesce(p.submittedAt, p.createdAt))) from PeerMeetingReport p "
			+ "where p.mentorId in :userIds group by p.mentorId")
	List<UserMoment> lastReportOf(@Param("userIds") Collection<UUID> userIds);
}
