package com.dps.teknokent.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.dps.teknokent.entity.IskurGroupTaskCompletion;

public interface IskurGroupTaskCompletionRepository extends JpaRepository<IskurGroupTaskCompletion, UUID> {

	List<IskurGroupTaskCompletion> findByGroupTaskIdIn(Collection<UUID> groupTaskIds);

	Optional<IskurGroupTaskCompletion> findByGroupTaskIdAndTeamId(UUID groupTaskId, UUID teamId);
}
