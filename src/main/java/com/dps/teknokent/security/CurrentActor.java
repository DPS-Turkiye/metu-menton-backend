package com.dps.teknokent.security;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.util.Texts;

public final class CurrentActor {

	private CurrentActor() {
	}

	/**
	 * The Firebase uid behind a bearer token, for /api/onboarding paths that run before the account is approved
	 * (or exists). Only a Firebase login or an account signed in through one carries it.
	 */
	public static String firebaseUid() {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof FirebaseIdentity identity) {
			return identity.uid();
		}
		if (authentication != null
				&& authentication.getPrincipal() instanceof AppUserPrincipal principal
				&& principal.firebaseUid() != null
				&& !principal.firebaseUid().isBlank()) {
			return principal.firebaseUid();
		}
		throw new InvalidRequestException("A Firebase session is required.");
	}

	/**
	 * The signed-in account (session cookie or Firebase token) behind the request; 401 for anyone else. The id the
	 * request names is never used: the caller is always the principal. It is still accepted so the endpoints that
	 * send it keep working.
	 */
	public static UUID resolve(@Nullable UUID requestedActorId) {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof AppUserPrincipal principal) {
			return principal.id();
		}
		throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, Texts.forRequest("error.signInRequired"));
	}

	/**
	 * When the signed-in caller last entered their credentials; null without an account session or when the token
	 * did not say.
	 */
	public static @Nullable Instant signedInAt() {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof AppUserPrincipal principal) {
			return principal.signedInAt();
		}
		return null;
	}

	/**
	 * The caller's own account from their verified sign-in; 403 instead of {@link #resolve}'s 401 for anyone else,
	 * for endpoints that take no actor id at all.
	 */
	public static UUID requireSignedIn() {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof AppUserPrincipal principal) {
			return principal.id();
		}
		throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.signInRequiredForAction"));
	}

	/**
	 * The office-hours person behind the request's office-hours session (an LTI launch); 403 for anyone else. The
	 * office-hours endpoints name that person in their path, and it must be this one.
	 */
	public static UUID officeHoursUser() {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof OfficeHoursPrincipal principal) {
			return principal.userId();
		}
		throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No office-hours session");
	}

	/** Like {@link #officeHoursUser()}, for an endpoint that names the person: it must be the session's own. */
	public static UUID requireOfficeHoursUser(UUID named) {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof OfficeHoursPrincipal principal
				&& principal.userId().equals(named)) {
			return named;
		}
		throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This is not your office-hours session");
	}
}
