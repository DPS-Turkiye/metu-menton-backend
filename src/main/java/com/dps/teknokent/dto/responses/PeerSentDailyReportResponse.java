package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;

import com.dps.teknokent.domain.PeerReportStatus;

/**
 * One daily report the mentor sent, for "Geçmiş raporlar": its day, where it stands now (in review or approved), when
 * it was sent and whether that was after the day's deadline.
 */
public record PeerSentDailyReportResponse(LocalDate date, PeerReportStatus status, Instant submittedAt, boolean late) {
}
