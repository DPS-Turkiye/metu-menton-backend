package com.dps.teknokent.dto.responses;

import java.time.LocalDate;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.IskurReportFrequency;

/**
 * How a program's team members send their work log this week, the change that waits for its Monday, and the Monday a
 * choice made now starts on.
 */
public record IskurReportFrequencyResponse(IskurReportFrequency current, @Nullable Upcoming upcoming,
		LocalDate changesFrom) {

	public record Upcoming(IskurReportFrequency frequency, LocalDate from) {
	}
}
