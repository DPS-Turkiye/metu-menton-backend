package com.dps.teknokent.controller;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.dto.requests.StartSessionRequest;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.security.SessionTokenService;
import com.dps.teknokent.service.AppUserService;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The browser's session with the API. After signing in to Firebase the page sends its ID token here once; the
 * answer sets an HttpOnly cookie, and every later call is made on that cookie instead of a token the page holds.
 */
@RestController
@RequestMapping("/api/auth/session")
@RequiredArgsConstructor
@Slf4j
public class AuthSessionController {

	private static final String BEARER_PREFIX = "Bearer ";

	private final SessionTokenService sessions;
	private final AppUserService users;

	/**
	 * Only a Firebase token buys a session; a session cannot renew itself, so one taken from a browser ends
	 * on its own when its token expires.
	 */
	@PostMapping
	public ResponseEntity<Void> start(HttpServletRequest request,
			@RequestBody(required = false) @Nullable StartSessionRequest body) {
		if (!sessions.enabled()) {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Sessions are not configured");
		}
		String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
		if (authorization == null || !authorization.startsWith(BEARER_PREFIX)) {
			throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "A Firebase sign-in is required");
		}
		UUID userId = CurrentActor.requireSignedIn();
		String token = sessions.issue(userId, CurrentActor.signedInAt());
		try {
			users.recordSeen(userId);
		} catch (DataAccessException failure) {
			// The stamp only feeds the coordinator's warnings; it must not stop a sign-in.
			log.warn("Could not record that {} was seen", userId, failure);
		}
		boolean remember = body != null && Boolean.TRUE.equals(body.remember());
		return ResponseEntity.noContent()
				.header(HttpHeaders.SET_COOKIE,
						SessionTokenService.cookie(token, remember ? sessions.ttl() : null).toString())
				.build();
	}

	/** Signing out: drops the cookie, whether or not it was still good. */
	@DeleteMapping
	public ResponseEntity<Void> end() {
		return ResponseEntity.noContent()
				.header(HttpHeaders.SET_COOKIE, SessionTokenService.clearedCookie().toString())
				.build();
	}
}
