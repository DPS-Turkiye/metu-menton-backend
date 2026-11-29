package com.dps.teknokent.dto.requests;

import java.time.Instant;
import java.util.UUID;

import com.dps.teknokent.domain.MeetingStatus;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record LogMeetingRequest(
		// Ignored: the caller is always the signed-in account. Still accepted while clients send it.
		UUID mentorId,
		@NotNull Instant scheduledAt,
		@NotNull @Min(1) Integer durationMinutes,
		@Size(max = 10000) String agenda,
		@Size(max = 10000) String notes,
		@Size(max = 10000) String outcomes,
		@NotNull MeetingStatus status,
		@Size(max = 2048) String meetLink,
		Boolean transcribeRequested) {

	public LogMeetingRequest withMentor(UUID mentor) {
		return new LogMeetingRequest(mentor, scheduledAt, durationMinutes, agenda, notes, outcomes, status, meetLink,
				transcribeRequested);
	}
}
