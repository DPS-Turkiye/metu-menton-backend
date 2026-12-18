package com.dps.teknokent.dto.requests;

import jakarta.validation.constraints.NotNull;

/** {@code emails} may be left out, by a client from before it existed: the stored value then stays. */
public record UpdateNotificationPreferencesRequest(
		@NotNull Boolean messages,
		@NotNull Boolean meetingReminders,
		@NotNull Boolean meetingChanges,
		@NotNull Boolean newTasks,
		@NotNull Boolean taskDeadlines,
		@NotNull Boolean startupActivity,
		Boolean emails) {
}
