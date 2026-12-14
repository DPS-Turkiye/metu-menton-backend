package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

/** "Başka saat öner": one of the mentor's free slots for a peer match's session. */
public record ProposePeerSessionTimeRequest(@NotNull UUID slotId) {
}
