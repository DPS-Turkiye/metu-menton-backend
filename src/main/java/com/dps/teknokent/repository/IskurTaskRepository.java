package com.dps.teknokent.repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.domain.IskurTaskKind;
import com.dps.teknokent.domain.IskurTaskStatus;
import com.dps.teknokent.entity.IskurTask;

import jakarta.persistence.LockModeType;

public interface IskurTaskRepository extends JpaRepository<IskurTask, UUID> {

	/** The task, locked until the transaction ends: its files are counted and changed one request at a time. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select t from IskurTask t where t.id = :id")
	Optional<IskurTask> findForUpdate(@Param("id") UUID id);

	/** The person's open tasks of one kind ("öğrenci başına tek katkı projesi"). */
	List<IskurTask> findByProgramIdAndAssigneeIdAndKindAndStatus(UUID programId, UUID assigneeId, IskurTaskKind kind,
			IskurTaskStatus status);

	List<IskurTask> findByTeamIdAndDueDateBetweenOrderByDueDateAscCreatedAtAsc(UUID teamId, LocalDate from,
			LocalDate to);

	List<IskurTask> findByAssigneeIdAndTeamIdAndDueDateBetweenOrderByDueDateAscCreatedAtAsc(UUID assigneeId,
			UUID teamId, LocalDate from, LocalDate to);

	/** The person tasks leaders made from these coordinator tasks ("Göreve dönüştür"). */
	List<IskurTask> findByGroupTaskIdIn(Collection<UUID> groupTaskIds);

	/**
	 * Person tasks made from a coordinator's task keep their text but lose the link when it goes. The column is never
	 * written through the entity, so this clears it in the table; PostgreSQL's ON DELETE SET NULL would do the same.
	 */
	@Modifying(flushAutomatically = true)
	@Query("update IskurTask t set t.groupTaskId = null where t.groupTaskId = :groupTaskId")
	int unlinkGroupTask(@Param("groupTaskId") UUID groupTaskId);

	/** Open tasks of the programs that were due before {@code day}. */
	long countByProgramIdInAndStatusAndDueDateBefore(Collection<UUID> programIds, IskurTaskStatus status,
			LocalDate day);

	List<IskurTask> findByProgramId(UUID programId);
}
