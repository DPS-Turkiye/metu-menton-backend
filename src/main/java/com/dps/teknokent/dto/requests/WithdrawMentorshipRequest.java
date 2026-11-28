package com.dps.teknokent.dto.requests;

import java.util.UUID;

/** The requester is the caller; {@code requesterId} is ignored. */
public record WithdrawMentorshipRequest(UUID requesterId) {
}
