package com.dps.teknokent.dto.responses;

import java.time.LocalDate;
import java.util.UUID;

/**
 * The coordinator home's İŞKUR box, for one program: how many interns have not sent last week's log, and how many
 * sent weeks have waited for their reviewer at least {@code waitDays} days.
 */
public record IskurWeekSummaryResponse(UUID programId, String programName, LocalDate lastWeek, int notSentLastWeek,
		int waitingLong, int waitDays) {
}
