package com.dps.teknokent.controller;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.domain.IdentityKind;
import com.dps.teknokent.dto.responses.InstitutionCustomTokenResponse;
import com.dps.teknokent.dto.responses.InstitutionLoginProvidersResponse;
import com.dps.teknokent.dto.responses.InstitutionLoginStartResponse;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.security.SessionTokenService;
import com.dps.teknokent.security.institution.DevInstitutionLoginProvider;
import com.dps.teknokent.service.InstitutionLoginService;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;

/**
 * Sign-in through an institution (ODTÜ), called by the browser before anyone is signed in, so these paths are
 * public. The browser holds the state; the one-time code is traded inside {@code complete} and never leaves.
 */
@RestController
@RequestMapping("/api/auth/institution")
@RequiredArgsConstructor
@Tag(name = "Auth")
public class InstitutionLoginController {

	/**
	 * Binds a login to the browser that started it. The state proves the callback belongs to a login this server
	 * started, but not to this browser: without the binding, a callback link from someone else's login would sign
	 * the visitor into that person's account (login CSRF). __Host-: no sibling *.menton.com.tr host can set it.
	 */
	static final String BINDING_COOKIE = "__Host-menton_institution_login";
	/** As long as the state is kept. */
	private static final Duration BINDING_TTL = Duration.ofMinutes(10);
	private static final String BINDING_SEPARATOR = "|";

	private final InstitutionLoginService institutionLoginService;
	private final ObjectProvider<DevInstitutionLoginProvider> devStub;

	/** Where to send the browser to sign in at the institution; sets the binding cookie. */
	@PostMapping("/{provider}/start")
	public ResponseEntity<InstitutionLoginStartResponse> start(@PathVariable String provider) {
		InstitutionLoginStartResponse started = institutionLoginService.start(provider);
		ResponseCookie binding = binding(provider + BINDING_SEPARATOR + started.state(), BINDING_TTL);
		return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, binding.toString()).body(started);
	}

	/**
	 * What the institution sent back, from the browser that started the login, traded for a Firebase custom token
	 * in one call so the one-time code never reaches the browser. Only once: the binding is cleared whatever the
	 * outcome, and any Menton session in this browser ends, so the sign-in that follows starts from nobody.
	 */
	@PostMapping("/{provider}/complete")
	public ResponseEntity<InstitutionCustomTokenResponse> complete(@PathVariable String provider,
			@CookieValue(name = BINDING_COOKIE, required = false) @Nullable String bound,
			@Valid @RequestBody CallbackRequest request) {
		HttpHeaders cleared = new HttpHeaders();
		cleared.add(HttpHeaders.SET_COOKIE, binding("", Duration.ZERO).toString());
		cleared.add(HttpHeaders.SET_COOKIE, SessionTokenService.clearedCookie().toString());
		if (!startedHere(bound, provider, request.state())) {
			return ResponseEntity.badRequest().headers(cleared).build();
		}
		String code = institutionLoginService.complete(provider, request.state(), request.params());
		return ResponseEntity.ok().headers(cleared)
				.body(new InstitutionCustomTokenResponse(institutionLoginService.exchange(code)));
	}

	/** Which institution logins are on here, so the login page shows a button only for one that works. */
	@GetMapping("/providers")
	public InstitutionLoginProvidersResponse providers() {
		return new InstitutionLoginProvidersResponse(institutionLoginService.enabledProviders());
	}

	/** The personas the dev login page offers; a 404 whenever the stub is off. */
	@GetMapping("/" + DevInstitutionLoginProvider.ID + "/dev-personas")
	public List<DevPersonaResponse> devPersonas() {
		DevInstitutionLoginProvider stub = devStub.getIfAvailable();
		if (stub == null) {
			throw new ResourceNotFoundException("The dev login stub is off.");
		}
		return stub.personas().stream()
				.map(persona -> new DevPersonaResponse(persona.id(), persona.label(), persona.fullName(),
						persona.kinds()))
				.toList();
	}

	private static boolean startedHere(@Nullable String bound, String provider, String state) {
		if (bound == null) {
			return false;
		}
		byte[] expected = (provider + BINDING_SEPARATOR + state).getBytes(StandardCharsets.UTF_8);
		return MessageDigest.isEqual(expected, bound.getBytes(StandardCharsets.UTF_8));
	}

	/** Lax: the browser comes back from the institution with a top-level GET, then calls here from the app. */
	private static ResponseCookie binding(String value, Duration maxAge) {
		return ResponseCookie.from(BINDING_COOKIE, value)
				.httpOnly(true)
				.secure(true)
				.sameSite("Lax")
				.path("/")
				.maxAge(maxAge)
				.build();
	}

	/** {@code params}: what the institution sent back (for the dev stub, {@code persona}). */
	public record CallbackRequest(@NotBlank String state, Map<String, String> params) {
	}

	public record DevPersonaResponse(String id, String label, String fullName, Set<IdentityKind> kinds) {
	}
}
