package com.dps.teknokent.dto.requests;

import java.util.UUID;

/**
 * Another startup or another mentor for a meeting. A startup must be one the mentor may plan a meeting with, so a
 * program's startup comes with its {@code programId}.
 */
public record InviteMeetingGuestRequest(UUID organizationId, UUID mentorId, UUID programId) {

	public InviteMeetingGuestRequest(UUID organizationId, UUID mentorId) {
		this(organizationId, mentorId, null);
	}
}
