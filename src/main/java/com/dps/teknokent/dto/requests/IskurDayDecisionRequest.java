package com.dps.teknokent.dto.requests;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.IskurWeekDecision;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** One decision for one or more sent days of a week: the same checks and reason as {@link IskurWeekDecisionRequest}. */
public record IskurDayDecisionRequest(
		@Nullable UUID actorId,
		@NotEmpty @Size(max = 7) List<@NotNull LocalDate> dates,
		@NotNull IskurWeekDecision decision,
		boolean timeMatchesWork,
		boolean effortDocumented,
		boolean outputsSufficient,
		@Size(max = 500) String reason) {

	/** What the reviewer said, without the days it is about. */
	public IskurWeekDecisionRequest review() {
		return new IskurWeekDecisionRequest(actorId, decision, timeMatchesWork, effortDocumented, outputsSufficient,
				reason);
	}
}
