package com.dps.teknokent.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A team leader's "Tamamlandı" on a coordinator's task, for their own team; no row means still open. */
@Entity
@Table(name = "iskur_group_task_completion", uniqueConstraints = @UniqueConstraint(name = "uq_iskur_group_task_completion", columnNames = {
		"group_task_id", "team_id" }))
@Getter
@Setter
@NoArgsConstructor
public class IskurGroupTaskCompletion {

	@Id
	private UUID id;

	@Column(name = "group_task_id", nullable = false, updatable = false)
	private UUID groupTaskId;

	@Column(name = "team_id", nullable = false, updatable = false)
	private UUID teamId;

	@Column(name = "completed_by")
	private UUID completedBy;

	@Column(name = "completed_at", nullable = false)
	private Instant completedAt;

	@Column(name = "output_link", length = 500)
	private String outputLink;

	@Column(name = "output_note", length = 500)
	private String outputNote;

	public IskurGroupTaskCompletion(UUID groupTaskId, UUID teamId) {
		this.id = UUID.randomUUID();
		this.groupTaskId = groupTaskId;
		this.teamId = teamId;
	}
}
