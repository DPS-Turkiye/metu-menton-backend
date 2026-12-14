package com.dps.teknokent.dto.requests;

import java.util.UUID;

import com.dps.teknokent.domain.PeerTopicCategory;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A coordinator pairs a student with a peer mentor of the program and proposes one of the mentor's free times for
 * their first session. {@code override} confirms a match the screen warned about (the mentor is full, takes no new
 * requests, or does not list the category). The note goes to both students.
 */
public record CreatePeerHandMatchRequest(
		UUID actorId,
		@NotNull UUID programId,
		@NotNull UUID studentId,
		@NotNull UUID mentorId,
		@NotNull PeerTopicCategory category,
		@NotNull UUID slotId,
		@Size(max = 500) String note,
		boolean override) {
}
