package com.dps.teknokent.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.dps.teknokent.domain.IskurReportFrequency;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** From this Monday on, the program's team members send their work log this way, until a later change. */
@Entity
@Table(name = "iskur_report_frequency", uniqueConstraints = @UniqueConstraint(name = "uq_iskur_report_frequency", columnNames = {
		"program_id", "effective_from" }))
@Getter
@NoArgsConstructor
public class IskurReportFrequencyChange {

	@Id
	private UUID id;

	@Column(name = "program_id", nullable = false, updatable = false)
	private UUID programId;

	@Column(name = "effective_from", nullable = false, updatable = false)
	private LocalDate effectiveFrom;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 16)
	private IskurReportFrequency frequency;

	@Column(name = "chosen_by")
	private UUID chosenBy;

	@Column(name = "chosen_at", nullable = false)
	private Instant chosenAt;

	public IskurReportFrequencyChange(UUID programId, LocalDate effectiveFrom) {
		this.id = UUID.randomUUID();
		this.programId = programId;
		this.effectiveFrom = effectiveFrom;
	}

	public void choose(IskurReportFrequency chosen, UUID coordinatorId, Instant now) {
		this.frequency = chosen;
		this.chosenBy = coordinatorId;
		this.chosenAt = now;
	}
}
