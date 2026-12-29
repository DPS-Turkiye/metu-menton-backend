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

/**
 * One sent day of an intern's week; a day without a row was not sent, so a day is never a draft. Decided on only in a
 * "daily" program. Its lines are the week's entries of that date.
 */
@Entity
@Table(name = "iskur_work_day", uniqueConstraints = @UniqueConstraint(name = "uq_iskur_work_day", columnNames = {
		"week_id", "work_date" }))
@Getter
@NoArgsConstructor
public class IskurWorkDay extends IskurReviewedLog {

	@Id
	private UUID id;

	@Column(name = "week_id", nullable = false, updatable = false)
	private UUID weekId;

	@Column(name = "work_date", nullable = false, updatable = false)
	private LocalDate workDate;

	/** A new day still has to be {@link #submit sent} before it is saved. */
	public IskurWorkDay(UUID weekId, LocalDate workDate, Instant now) {
		super(IskurWeekStatus.SUBMITTED, now);
		this.id = UUID.randomUUID();
		this.weekId = weekId;
		this.workDate = workDate;
	}
}
