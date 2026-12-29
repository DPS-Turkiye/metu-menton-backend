package com.dps.teknokent.dto.responses;

/**
 * A week's days in numbers, for a program that sends days. {@code waiting} and {@code approved} stay 0 in "both", where
 * only the week is decided; {@code missed} are the days that are over, have logged work and were not sent.
 */
public record IskurDayCounts(int sent, int waiting, int approved, int missed) {
}
