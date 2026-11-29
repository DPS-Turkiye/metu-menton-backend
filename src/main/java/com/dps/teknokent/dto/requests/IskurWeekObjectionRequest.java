package com.dps.teknokent.dto.requests;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The intern's answer to a revision or a rejection ("Öğrenci gerekçeyi görür ve itiraz edebilir"). */
public record IskurWeekObjectionRequest(@Nullable UUID actorId, @NotBlank @Size(max = 500) String objection) {
}
