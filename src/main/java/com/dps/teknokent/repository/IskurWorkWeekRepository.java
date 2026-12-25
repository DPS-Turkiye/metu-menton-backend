package com.dps.teknokent.repository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.domain.IskurWeekStatus;
import com.dps.teknokent.entity.IskurWorkWeek;

public interface IskurWorkWeekRepository extends JpaRepository<IskurWorkWeek, UUID> {

	Optional<IskurWorkWeek> findByProgramIdAndUserIdAndWeekStart(UUID programId, UUID userId, LocalDate weekStart);

	List<IskurWorkWeek> findByProgramIdAndWeekStartAndUserIdIn(UUID programId, LocalDate weekStart,
			Collection<UUID> userIds);

	List<IskurWorkWeek> findByProgramIdAndWeekStartIn(UUID programId, Collection<LocalDate> weekStarts);

	List<IskurWorkWeek> findByProgramIdAndStatus(UUID programId, IskurWeekStatus status);

	/** Weeks whose current decision the intern objected to since {@code since}; a resend clears the objection. */
	long countByProgramIdInAndObjectedAtAfter(Collection<UUID> programIds, Instant since);

	/** Each intern's latest weekly log started or sent; a reviewer's decision is not the intern's activity. */
	@Query("select new com.dps.teknokent.repository.UserMoment(w.userId, max(coalesce(w.submittedAt, w.createdAt))) from IskurWorkWeek w "
			+ "where w.userId in :userIds group by w.userId")
	List<UserMoment> lastWeekActivityOf(@Param("userIds") Collection<UUID> userIds);

	List<IskurWorkWeek> findByProgramIdAndWeekStartBetween(UUID programId, LocalDate first, LocalDate last);
}
