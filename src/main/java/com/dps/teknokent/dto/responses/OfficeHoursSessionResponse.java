package com.dps.teknokent.dto.responses;

import java.util.UUID;

/** Who the office-hours session (an LTI launch) belongs to. */
public record OfficeHoursSessionResponse(UUID userId, String fullName) {
}
