package com.dps.teknokent.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.dps.teknokent.domain.IskurGroupTaskScope;
import com.dps.teknokent.domain.IskurTaskKind;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A coordinator's task of the week for a unit or one team. It lands with the team leaders, who split it into person
 * tasks with "Görev ata"; only those person tasks count toward anyone's team time.
 */
@Entity
@Table(name = "iskur_group_task")
@Getter
@Setter
@NoArgsConstructor
public class IskurGroupTask {

	@Id
	private UUID id;

	@Column(name = "program_id", nullable = false, updatable = false)
	private UUID programId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 8, updatable = false)
	private IskurGroupTaskScope scope;

	/** The unit, also for a team task: teams never move between units, so a team's unit is fixed. */
	@Column(name = "unit_id", nullable = false, updatable = false)
	private UUID unitId;

	@Column(name = "team_id", updatable = false)
	private UUID teamId;

	@Column(name = "week_start", nullable = false, updatable = false)
	private LocalDate weekStart;

	@Column(name = "created_by")
	private UUID createdBy;

	@Column(nullable = false, length = 200)
	private String title;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 24)
	private IskurTaskKind kind;

	/** A guide for the leaders' person tasks; it is never counted as anyone's time. */
	@Column(name = "estimated_minutes")
	private Integer estimatedMinutes;

	@Column(name = "due_date")
	private LocalDate dueDate;

	@Column(name = "needs_output", nullable = false)
	private boolean needsOutput;

	@Column(length = 1000)
	private String description;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	/** Boxed so a new task (null) is persisted, not merged: its id is assigned before the first save. */
	@Version
	@Column(nullable = false)
	private Long version;

	public IskurGroupTask(UUID programId, IskurGroupTaskScope scope, UUID unitId, UUID teamId, LocalDate weekStart,
			UUID createdBy, Instant now) {
		this.id = UUID.randomUUID();
		this.programId = programId;
		this.scope = scope;
		this.unitId = unitId;
		this.teamId = teamId;
		this.weekStart = weekStart;
		this.createdBy = createdBy;
		this.createdAt = now;
		this.updatedAt = now;
	}
}
