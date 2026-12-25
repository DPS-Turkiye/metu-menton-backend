package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;

/**
 * A mentor's row in a program.
 *
 * @param email for the people running the program, and on a mentor's own row in their programs list; null
 *              for anyone else, including on the program page
 */
public record ProgramMentorResponse(
		UUID mentorId,
		String fullName,
		@Nullable String email,
		ProgramMentorStatus status,
		ProgramMentorInvitedBy invitedBy,
		Instant createdAt,
		String role) {
}
