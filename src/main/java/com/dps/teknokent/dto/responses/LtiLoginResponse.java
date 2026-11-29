package com.dps.teknokent.dto.responses;

/**
 * Where the browser goes next: Moodle's authorization endpoint with this launch's state and nonce. The state is
 * also kept in the browser, so that only the browser that started a launch can finish it.
 */
public record LtiLoginResponse(String redirectUrl, String state) {
}
