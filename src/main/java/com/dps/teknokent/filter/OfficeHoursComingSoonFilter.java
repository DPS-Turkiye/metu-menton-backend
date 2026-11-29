package com.dps.teknokent.filter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import com.dps.teknokent.dto.responses.ApiErrorResponse;
import com.dps.teknokent.util.RequestPaths;
import com.dps.teknokent.util.Texts;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * While Office Hours is "coming soon" (OFFICE_HOURS_ENABLED not {@code true}), its endpoints answer only the admin:
 * everyone else signed in gets 403 {@value #CODE}, which the frontend reads as "not open yet". The web's own proxy
 * did this while it stood between the browser and these endpoints; the browser now calls them directly.
 *
 * <p>A caller who is not signed in passes on to the chain's own 401, so an admin whose session has lapsed is asked
 * to sign in rather than told Office Hours is closed. It runs after authentication and before authorization, inside
 * the security chain, so the firewall has already refused encoded or non-normalized paths.
 */
public class OfficeHoursComingSoonFilter extends OncePerRequestFilter {

	public static final String CODE = "OFFICE_HOURS_COMING_SOON";

	private static final List<RequestMatcher> OFFICE_HOURS_PATHS = List.of(
			"/api/office-hours",
			"/api/office-hours/**",
			"/api/coordinator/programs/*/office-hours",
			"/api/coordinator/programs/*/office-hours/**",
			"/api/coordinator/programs/*/academics",
			"/api/coordinator/programs/*/academics/**")
			.stream()
			.<RequestMatcher>map(PathPatternRequestMatcher::pathPattern)
			.toList();

	/**
	 * A Moodle launch starts an office-hours session without any sign-in, so it is closed to everyone while Office
	 * Hours is coming soon, not only to the signed in. The public key set stays open: it opens nothing.
	 */
	private static final List<RequestMatcher> LAUNCH_PATHS = List.of("/api/lti/login", "/api/lti/launch")
			.stream()
			.<RequestMatcher>map(PathPatternRequestMatcher::pathPattern)
			.toList();

	private final boolean enabled;
	private final JsonMapper jsonMapper;

	public OfficeHoursComingSoonFilter(boolean enabled, JsonMapper jsonMapper) {
		this.enabled = enabled;
		this.jsonMapper = jsonMapper;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return enabled || (OFFICE_HOURS_PATHS.stream().noneMatch(matcher -> matcher.matches(request))
				&& !isLaunch(request));
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		Authentication caller = SecurityContextHolder.getContext().getAuthentication();
		if (!isLaunch(request) && (caller == null || !signedIn(caller) || isAdmin(caller))) {
			chain.doFilter(request, response);
			return;
		}
		HttpStatus status = HttpStatus.FORBIDDEN;
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.setCharacterEncoding("UTF-8");
		jsonMapper.writeValue(response.getOutputStream(), new ApiErrorResponse(
				Instant.now(), status.value(), status.getReasonPhrase(),
				Texts.forRequest("error.officeHoursComingSoon"),
				RequestPaths.redacted(request.getRequestURI()), Map.of(), CODE));
	}

	private static boolean isLaunch(HttpServletRequest request) {
		return LAUNCH_PATHS.stream().anyMatch(matcher -> matcher.matches(request));
	}

	private static boolean signedIn(Authentication caller) {
		return caller.isAuthenticated() && !(caller instanceof AnonymousAuthenticationToken);
	}

	private static boolean isAdmin(Authentication caller) {
		return caller.getAuthorities().stream().anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
	}
}
