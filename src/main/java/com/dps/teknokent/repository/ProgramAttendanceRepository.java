package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.entity.ProgramAttendance;

public interface ProgramAttendanceRepository extends JpaRepository<ProgramAttendance, UUID> {

	Optional<ProgramAttendance> findByProgramIdAndUserIdAndWeekNumber(UUID programId, UUID userId, int weekNumber);

	List<ProgramAttendance> findByProgramIdAndWeekNumberBetween(UUID programId, int fromWeek, int toWeek);

	List<ProgramAttendance> findByProgramId(UUID programId);

	/** Who checked in to the program in [from, until). */
	@Query("""
			select distinct row.userId from ProgramAttendance row
			where row.programId = :programId and row.checkedInAt >= :from and row.checkedInAt < :until""")
	List<UUID> findUserIdsCheckedIn(@Param("programId") UUID programId, @Param("from") Instant from,
			@Param("until") Instant until);
}
