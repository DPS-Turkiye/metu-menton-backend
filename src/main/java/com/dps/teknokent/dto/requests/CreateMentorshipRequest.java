package com.dps.teknokent.dto.requests;

import java.time.LocalDate;
import java.util.UUID;

import com.dps.teknokent.domain.MentorshipStatus;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateMentorshipRequest(
		// The mentor is the caller; this is ignored and still accepted while clients send it.
		UUID mentorId,
		@NotNull UUID organizationId,
		@NotNull MentorshipStatus status,
		@NotNull LocalDate startDate,
		LocalDate endDate,
		@Min(1) @Max(7) Integer daysPerWeek,
		@Size(max = 5000) String goals) {

	public CreateMentorshipRequest withMentor(UUID mentor) {
		return new CreateMentorshipRequest(mentor, organizationId, status, startDate, endDate, daysPerWeek, goals);
	}
}
