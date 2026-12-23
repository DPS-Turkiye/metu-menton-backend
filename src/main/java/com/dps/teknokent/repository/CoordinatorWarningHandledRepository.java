package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.dps.teknokent.domain.CoordinatorWarningKind;
import com.dps.teknokent.entity.CoordinatorWarningHandled;

public interface CoordinatorWarningHandledRepository extends JpaRepository<CoordinatorWarningHandled, UUID> {

	List<CoordinatorWarningHandled> findByProgramIdInAndHandledAtAfter(Collection<UUID> programIds, Instant after);

	Optional<CoordinatorWarningHandled> findByProgramIdAndKindAndSubjectKey(UUID programId,
			CoordinatorWarningKind kind, String subjectKey);
}
