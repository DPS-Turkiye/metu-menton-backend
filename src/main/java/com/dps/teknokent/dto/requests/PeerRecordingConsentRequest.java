package com.dps.teknokent.dto.requests;

import jakarta.validation.constraints.NotNull;

/** {@code consent}: true agrees to record the session, false takes the agreement back. */
public record PeerRecordingConsentRequest(@NotNull Boolean consent) {
}
