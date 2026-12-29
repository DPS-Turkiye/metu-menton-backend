package com.dps.teknokent.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.dps.teknokent.entity.IskurReportFrequencyChange;

public interface IskurReportFrequencyRepository extends JpaRepository<IskurReportFrequencyChange, UUID> {

	List<IskurReportFrequencyChange> findByProgramIdOrderByEffectiveFromAsc(UUID programId);
}
