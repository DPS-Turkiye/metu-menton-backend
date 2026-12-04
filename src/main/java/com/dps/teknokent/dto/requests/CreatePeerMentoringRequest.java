package com.dps.teknokent.dto.requests;

import java.util.UUID;

import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerTopicCategory;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A student asks a peer mentor of their program for help on one of the board's categories, at one of the mentor's
 * free slots: the time is held while the request is open and becomes the first meeting when the mentor accepts. The
 * format is online, or face to face at the mentor's place when they name one; left out, the request names none.
 */
public record CreatePeerMentoringRequest(
		UUID actorId,
		@NotNull UUID mentorId,
		@NotNull PeerTopicCategory category,
		@NotBlank @Size(min = 20, max = 1000) String message,
		@NotNull UUID slotId,
		PeerMeetingFormat format) {
}
