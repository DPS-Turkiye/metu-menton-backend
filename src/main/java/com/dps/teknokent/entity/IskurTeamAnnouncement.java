package com.dps.teknokent.entity;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** The İŞKUR team an intern was last told about. It outlives the placement, so nobody hears about one team twice. */
@Entity
@Table(name = "iskur_team_announcement", uniqueConstraints = @UniqueConstraint(name = "uq_iskur_team_announcement", columnNames = {
		"program_id", "user_id" }))
@Getter
@NoArgsConstructor
public class IskurTeamAnnouncement {

	@Id
	private UUID id;

	@Column(name = "program_id", nullable = false, updatable = false)
	private UUID programId;

	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	/** Null once that team is deleted: they were told before, about a team that is no more. */
	@Column(name = "team_id")
	private UUID teamId;

	@Column(name = "announced_by")
	private UUID announcedBy;

	@Column(name = "announced_at", nullable = false)
	private Instant announcedAt;

	/** The queued e-mail; null when none was sent (mail off, or a test address). */
	@Column(name = "mail_id")
	private UUID mailId;

	@Column(name = "mail_failed_at")
	private Instant mailFailedAt;

	public IskurTeamAnnouncement(UUID programId, UUID userId) {
		this.id = UUID.randomUUID();
		this.programId = programId;
		this.userId = userId;
	}

	/** {@code actorId} is null when an approved team change told them. */
	public void tell(UUID team, @Nullable UUID actorId, @Nullable UUID mail, Instant now) {
		this.teamId = team;
		this.announcedBy = actorId;
		this.announcedAt = now;
		this.mailId = mail;
		this.mailFailedAt = null;
	}

	public void mailFailed(Instant now) {
		this.mailFailedAt = now;
	}
}
