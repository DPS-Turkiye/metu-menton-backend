package com.dps.teknokent.dto.requests;

import jakarta.validation.constraints.Size;

/** Ending a peer mentoring or one of its sessions; the reason is optional and goes to the other person. */
public record PeerCancellationRequest(@Size(max = 500) String reason) {
}
