package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.domain.IskurWeekStatus;
import com.dps.teknokent.entity.IskurWorkDay;

public interface IskurWorkDayRepository extends JpaRepository<IskurWorkDay, UUID> {

	List<IskurWorkDay> findByWeekIdOrderByWorkDateAsc(UUID weekId);

	List<IskurWorkDay> findByWeekIdInOrderByWorkDateAsc(Collection<UUID> weekIds);

	boolean existsByWeekId(UUID weekId);

	@Query("select d from IskurWorkDay d, IskurWorkWeek w where w.id = d.weekId and w.programId = :programId "
			+ "and d.status = :status")
	List<IskurWorkDay> findByProgramIdAndStatus(@Param("programId") UUID programId,
			@Param("status") IskurWeekStatus status);

	/** Days whose current decision the intern objected to since {@code since}; a resend clears the objection. */
	@Query("select count(d) from IskurWorkDay d, IskurWorkWeek w where w.id = d.weekId and w.programId in :programIds "
			+ "and d.objectedAt > :since")
	long countObjectedAfter(@Param("programIds") Collection<UUID> programIds, @Param("since") Instant since);

	/** Each intern's latest sent day. */
	@Query("select new com.dps.teknokent.repository.UserMoment(w.userId, max(d.submittedAt)) from IskurWorkDay d, IskurWorkWeek w "
			+ "where w.id = d.weekId and w.userId in :userIds group by w.userId")
	List<UserMoment> lastDaySentOf(@Param("userIds") Collection<UUID> userIds);
}
