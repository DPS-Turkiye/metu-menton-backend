package com.dps.teknokent.dto.responses;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.PeerSessionReportState;

/**
 * One peer session as the staff open it from Görüşmeler: its list row, and where its meeting report stands.
 * {@code reportId} is set only when the report is {@code READABLE}, to open it through the review screens.
 */
public record ProgramPeerSessionDetailResponse(
		ProgramPeerSessionsResponse.Row session,
		PeerSessionReportState report,
		@Nullable UUID reportId) {
}
