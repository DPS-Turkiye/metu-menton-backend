package com.dps.teknokent.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.entity.IskurGroupTask;

import jakarta.persistence.LockModeType;

public interface IskurGroupTaskRepository extends JpaRepository<IskurGroupTask, UUID> {

	List<IskurGroupTask> findByProgramIdAndWeekStartOrderByCreatedAtAsc(UUID programId, LocalDate weekStart);

	List<IskurGroupTask> findByUnitIdAndWeekStartOrderByCreatedAtAsc(UUID unitId, LocalDate weekStart);

	/** The task, locked until the transaction ends: two leaders of one team marking it done must not interleave. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select t from IskurGroupTask t where t.id = :id")
	Optional<IskurGroupTask> findForUpdate(@Param("id") UUID id);
}
