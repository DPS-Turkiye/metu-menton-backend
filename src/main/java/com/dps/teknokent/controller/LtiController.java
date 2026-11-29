package com.dps.teknokent.controller;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

import com.dps.teknokent.dto.requests.LtiLaunchRequest;
import com.dps.teknokent.dto.requests.LtiLoginRequest;
import com.dps.teknokent.dto.responses.LtiLaunchResponse;
import com.dps.teknokent.dto.responses.LtiLoginResponse;
import com.dps.teknokent.security.LtiToolKeys;
import com.dps.teknokent.security.SessionTokenService;
import com.dps.teknokent.service.LtiLaunchService;

import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Moodle's LTI 1.3 steps, made by the browser itself: Moodle posts to the frontend's /lti/login and /lti/launch,
 * which send the browser on here unchanged (307), so the launch's session cookie is set on this host and no
 * server holds a credential for it. Failures go back to the frontend's launch-error page with a reason.
 */
@RestController
@RequestMapping("/api/lti")
@Tag(name = "LTI")
public class LtiController {

	/**
	 * Binds a launch to the browser that started it. The state proves the launch belongs to a login this server
	 * started, but not to this browser: without the binding, a launch form from someone else's login would open
	 * that person's office-hours session here (login CSRF). Like the office-hours session it is SameSite=None and
	 * Partitioned, since both steps run inside Moodle's iframe; __Host-: no sibling *.menton.com.tr host can set it.
	 */
	static final String STATE_COOKIE = "__Host-menton_lti_state";
	/** As long as the state is kept (LtiLoginStateStore). */
	private static final Duration STATE_TTL = Duration.ofMinutes(10);

	private final LtiLaunchService launchService;
	private final LtiToolKeys toolKeys;
	private final SessionTokenService sessions;
	private final String frontendUrl;

	public LtiController(LtiLaunchService launchService, LtiToolKeys toolKeys, SessionTokenService sessions,
			@Value("${app.mail.public-url:https://menton.com.tr}") String frontendUrl) {
		this.launchService = launchService;
		this.toolKeys = toolKeys;
		this.sessions = sessions;
		this.frontendUrl = frontendUrl;
	}

	/** The OIDC login initiation; Moodle may send it as a GET or a form POST. Answers with Moodle's auth URL. */
	@RequestMapping(path = "/login", method = { RequestMethod.GET, RequestMethod.POST })
	public ResponseEntity<?> login(@RequestParam MultiValueMap<String, String> form) {
		List<String> missing = missing(form, "iss", "login_hint", "target_link_uri");
		if (!missing.isEmpty()) {
			return misconfigured(missing);
		}
		LtiLoginRequest request = new LtiLoginRequest(form.getFirst("iss"), form.getFirst("login_hint"),
				form.getFirst("target_link_uri"), form.getFirst("lti_message_hint"), form.getFirst("client_id"),
				form.getFirst("lti_deployment_id"));
		LtiLoginResponse started;
		try {
			started = launchService.startLogin(request);
		} catch (ResponseStatusException refused) {
			return toLaunchError(refused.getStatusCode());
		}
		return ResponseEntity.status(HttpStatus.FOUND)
				.location(URI.create(started.redirectUrl()))
				.header(HttpHeaders.SET_COOKIE, stateCookie(started.state(), STATE_TTL).toString())
				.build();
	}

	/**
	 * Moodle's launch: the signed id_token and the state from the login step, from the browser that started it.
	 * Opens the office-hours session. Only once: the state cookie is cleared whatever the outcome.
	 */
	@PostMapping("/launch")
	public ResponseEntity<?> launch(@RequestParam MultiValueMap<String, String> form,
			@CookieValue(name = STATE_COOKIE, required = false) @Nullable String startedHere) {
		ResponseEntity<?> outcome = completeLaunch(form, startedHere);
		return ResponseEntity.status(outcome.getStatusCode())
				.headers(outcome.getHeaders())
				.header(HttpHeaders.SET_COOKIE, stateCookie("", Duration.ZERO).toString())
				.body(outcome.getBody());
	}

	private ResponseEntity<?> completeLaunch(MultiValueMap<String, String> form, @Nullable String startedHere) {
		List<String> missing = missing(form, "id_token", "state");
		if (!missing.isEmpty()) {
			return misconfigured(missing);
		}
		String state = form.getFirst("state");
		if (startedHere == null || state == null || !MessageDigest.isEqual(
				state.getBytes(StandardCharsets.UTF_8), startedHere.getBytes(StandardCharsets.UTF_8))) {
			return toLaunchError(HttpStatus.UNAUTHORIZED);
		}
		LtiLaunchResponse launch;
		try {
			launch = launchService.completeLaunch(new LtiLaunchRequest(form.getFirst("id_token"), state));
		} catch (ResponseStatusException refused) {
			return toLaunchError(refused.getStatusCode());
		}
		URI course = UriComponentsBuilder.fromUriString(frontendUrl)
				.pathSegment("office-hours", "courses", launch.courseId().toString())
				.build().toUri();
		// 303 so the browser follows Moodle's form POST with a GET.
		return ResponseEntity.status(HttpStatus.SEE_OTHER)
				.location(course)
				.header(HttpHeaders.SET_COOKIE,
						SessionTokenService.officeHoursCookie(sessions.issueOfficeHours(launch.userId())).toString())
				.build();
	}

	@GetMapping("/jwks")
	public Map<String, Object> keySet() {
		return toolKeys.publicKeySet();
	}

	private static List<String> missing(MultiValueMap<String, String> form, String... fields) {
		List<String> missing = new ArrayList<>();
		for (String field : fields) {
			String value = form.getFirst(field);
			if (value == null || value.isBlank()) {
				missing.add(field);
			}
		}
		return missing;
	}

	/** Only a Moodle set up wrong sends a form like this, so whoever configures it gets the fields back. */
	private static ResponseEntity<Map<String, String>> misconfigured(List<String> missing) {
		return ResponseEntity.badRequest().body(Map.of("code", "INVALID_REQUEST",
				"message", "Missing LTI fields: " + String.join(", ", missing)));
	}

	private ResponseEntity<Void> toLaunchError(HttpStatusCode status) {
		String reason = status.value() == 403 ? "no-role"
				: status.value() == 400 || status.value() == 401 ? "rejected"
						: "unavailable";
		URI page = UriComponentsBuilder.fromUriString(frontendUrl)
				.pathSegment("office-hours", "launch-error")
				.queryParam("reason", reason)
				.build().toUri();
		return redirect(HttpStatus.SEE_OTHER, page);
	}

	private static ResponseCookie stateCookie(String state, Duration maxAge) {
		return ResponseCookie.from(STATE_COOKIE, state)
				.httpOnly(true)
				.secure(true)
				.sameSite("None")
				.partitioned(true)
				.path("/")
				.maxAge(maxAge)
				.build();
	}

	private static ResponseEntity<Void> redirect(HttpStatus status, URI location) {
		return ResponseEntity.status(status).location(location).build();
	}
}
