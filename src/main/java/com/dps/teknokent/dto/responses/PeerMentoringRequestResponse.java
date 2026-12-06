package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerTopicCategory;

/**
 * A peer-mentoring request (frontend PeerMentoringRequest). People only, never a team: the student files it under a
 * hidden personal team that is never shown.
 */
public record PeerMentoringRequestResponse(
		UUID id,
		Person mentor,
		Person mentee,
		@Nullable PeerTopicCategory category,
		String message,
		MentorshipRequestStatus status,
		Instant createdAt,
		/* When the mentor accepted: the mentorship's start date; null until then. */
		Instant acceptedAt,
		/* The first meeting's time the student picked when sending it; null on requests sent before that. */
		@Nullable Instant proposedStartsAt,
		/* Online or face to face, as the student picked; null on requests sent before the choice existed. */
		@Nullable PeerMeetingFormat format,
		/* Who ended it, when and why, once the request is CANCELLED; null otherwise. */
		@Nullable Cancellation cancellation) {

	public record Person(UUID userId, String fullName, @Nullable String department) {
	}

	/** {@code byUserId} is null only if that account row is gone; an erased account keeps its id. */
	public record Cancellation(@Nullable UUID byUserId, Instant at, @Nullable String reason) {
	}
}
