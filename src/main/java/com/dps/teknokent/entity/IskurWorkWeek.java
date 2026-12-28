package com.dps.teknokent.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.dps.teknokent.domain.IskurWeekStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One intern's weekly log (3.2), sent to their leader, and the leader's decision on it (4.1). */
@Entity
@Table(name = "iskur_work_week", uniqueConstraints = @UniqueConstraint(name = "uq_iskur_work_week", columnNames = {
		"program_id", "user_id", "week_start" }))
@Getter
@Setter
@NoArgsConstructor
public class IskurWorkWeek extends IskurReviewedLog {

	@Id
	private UUID id;

	@Column(name = "program_id", nullable = false, updatable = false)
	private UUID programId;

	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	/** The Monday of the week. */
	@Column(name = "week_start", nullable = false, updatable = false)
	private LocalDate weekStart;

	public IskurWorkWeek(UUID programId, UUID userId, LocalDate weekStart, Instant now) {
		super(IskurWeekStatus.DRAFT, now);
		this.id = UUID.randomUUID();
		this.programId = programId;
		this.userId = userId;
		this.weekStart = weekStart;
	}
}
