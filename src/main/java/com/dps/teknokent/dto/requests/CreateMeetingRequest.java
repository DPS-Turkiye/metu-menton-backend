package com.dps.teknokent.dto.requests;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.dps.teknokent.domain.MeetingStatus;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A new meeting. A mentor names themselves as {@code mentorId} and the startup through one of their requests
 * ({@code mentorshipRequestId}), a program of theirs and one of its startups ({@code programId} and
 * {@code organizationId}), or a startup they mentor ({@code organizationId}). Without a mentor it is a meeting of the
 * caller's own team, whose startup may be left out.
 */
public record CreateMeetingRequest(
		UUID organizationId,
		UUID mentorId,
		@NotNull Instant scheduledAt,
		@NotNull @Min(1) Integer durationMinutes,
		@Size(max = 10000) String agenda,
		@Size(max = 10000) String notes,
		@Size(max = 10000) String outcomes,
		@Size(max = 2048) String meetLink,
		@NotNull MeetingStatus status,
		Boolean transcribeRequested,
		List<@Size(max = 500) String> requestedDocuments,
		UUID programId,
		UUID mentorshipRequestId) {

	public CreateMeetingRequest(
			UUID organizationId,
			UUID mentorId,
			Instant scheduledAt,
			Integer durationMinutes,
			String agenda,
			String notes,
			String outcomes,
			String meetLink,
			MeetingStatus status,
			Boolean transcribeRequested,
			List<String> requestedDocuments) {
		this(organizationId, mentorId, scheduledAt, durationMinutes, agenda, notes, outcomes, meetLink, status,
				transcribeRequested, requestedDocuments, null, null);
	}

	/** The same meeting with its startup and mentor settled. */
	public CreateMeetingRequest withParties(UUID organizationId, UUID mentorId) {
		return new CreateMeetingRequest(organizationId, mentorId, scheduledAt, durationMinutes, agenda, notes,
				outcomes, meetLink, status, transcribeRequested, requestedDocuments, programId, mentorshipRequestId);
	}
}
