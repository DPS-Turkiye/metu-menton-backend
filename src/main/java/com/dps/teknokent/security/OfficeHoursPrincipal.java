package com.dps.teknokent.security;

import java.util.UUID;

/** An office-hours person, signed in by an LTI launch from Moodle; not a Menton account. */
public record OfficeHoursPrincipal(UUID userId) {
}
