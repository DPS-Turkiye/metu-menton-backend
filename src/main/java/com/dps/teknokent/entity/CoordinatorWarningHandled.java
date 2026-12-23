package com.dps.teknokent.entity;

import java.time.Instant;
import java.util.UUID;

import com.dps.teknokent.domain.CoordinatorWarningKind;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A coordinator warning someone marked as handled, and how bad it was then: it stays hidden from the program's
 * coordinators for seven days unless its severity rises above {@code severity}.
 */
@Entity
@Table(name = "coordinator_warning_handled", uniqueConstraints = @UniqueConstraint(name = "uq_coordinator_warning_handled", columnNames = {
		"program_id", "kind", "subject_key" }))
@Getter
@Setter
@NoArgsConstructor
public class CoordinatorWarningHandled {

	@Id
	private UUID id;

	@Column(name = "program_id", nullable = false)
	private UUID programId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 24)
	private CoordinatorWarningKind kind;

	@Column(name = "subject_key", nullable = false, length = 120)
	private String subjectKey;

	@Column(nullable = false)
	private int severity;

	@Column(name = "handled_by")
	private UUID handledBy;

	@Column(name = "handled_at", nullable = false)
	private Instant handledAt;

	public CoordinatorWarningHandled(UUID programId, CoordinatorWarningKind kind, String subjectKey) {
		this.id = UUID.randomUUID();
		this.programId = programId;
		this.kind = kind;
		this.subjectKey = subjectKey;
	}
}
