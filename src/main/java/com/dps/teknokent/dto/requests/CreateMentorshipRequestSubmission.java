package com.dps.teknokent.dto.requests;

import java.util.UUID;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestUrgency;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A startup member's request to a mentor. The requester is the caller and the startup is theirs, so a client may
 * leave both out.
 */
public record CreateMentorshipRequestSubmission(
		UUID requesterId,
		UUID organizationId,
		@NotNull UUID mentorId,
		@NotBlank @Size(max = 255) String requestedForName,
		@NotBlank @Size(max = 255) String supportArea,
		@NotBlank @Size(max = 5000) String summary,
		@NotNull MentorshipRequestUrgency urgency,
		@NotNull MentorshipRequestFormat mentorshipFormat,
		@NotNull MeetingMode meetingMode,
		@Size(max = 5000) String requesterMessage,
		@Valid RecommendationSnapshotSubmission recommendationSnapshot,
		@Size(max = 5000) String expectedOutcome) {

	/** The same request, sent by {@code requester} for {@code organization}. */
	public CreateMentorshipRequestSubmission from(UUID requester, UUID organization) {
		return new CreateMentorshipRequestSubmission(requester, organization, mentorId, requestedForName, supportArea,
				summary, urgency, mentorshipFormat, meetingMode, requesterMessage, recommendationSnapshot,
				expectedOutcome);
	}
}
