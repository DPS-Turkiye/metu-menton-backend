package com.dps.teknokent.dto.requests;

/** {@code remember}: keep the session cookie after the browser closes ("remember me"). */
public record StartSessionRequest(Boolean remember) {
}
