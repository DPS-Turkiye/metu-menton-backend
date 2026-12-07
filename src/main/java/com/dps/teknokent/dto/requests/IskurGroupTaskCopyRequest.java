package com.dps.teknokent.dto.requests;

import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.NotNull;

/** "Geçen haftanın görevlerini kopyala": the week to copy into, from the week before it. */
public record IskurGroupTaskCopyRequest(@Nullable UUID actorId, @NotNull LocalDate weekStart) {
}
