package com.dps.teknokent.config;

import java.util.Arrays;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import com.dps.teknokent.domain.Edition;
import com.dps.teknokent.filter.EditionPathFilter;
import com.dps.teknokent.filter.OfficeHoursComingSoonFilter;
import com.dps.teknokent.filter.RateLimitingFilter;
import com.dps.teknokent.security.FirebaseBearerFilter;

import jakarta.servlet.DispatcherType;
import tools.jackson.databind.json.JsonMapper;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

	private static final List<String> DEV_CORS_ORIGIN_PATTERNS = List.of(
			"http://localhost:*",
			"http://127.0.0.1:*");

	private static final String[] PUBLIC_PATHS = {
			"/api/health",
			"/api/lti/jwks",
			"/ws/**",
			"/api/docs",
			"/api/docs/**",
			"/api/swagger-ui/**",
			"/api/v3/api-docs",
			"/api/v3/api-docs/**"
	};

	/**
	 * Called before anyone is signed in: "Şifremi unuttum" (the same answer for known and unknown addresses,
	 * rate-limited per address), the invite-code check on /invite, the one-click unsubscribe link in mail (its
	 * token is the proof), which AI features are on (the sign-up CV step reads it), and the program names the
	 * sign-up picker lists, which kinds of student program run (ODTÜ's sign-up asks about İŞKUR by it), and an
	 * office-hours calendar link.
	 */
	private static final String[] SIGNED_OUT_PATHS = {
			"/api/auth/password-reset",
			"/api/auth/invite-code/check",
			"/api/email-center/unsubscribe",
			"/api/ai-features",
			"/api/programs/names",
			"/api/programs/student-kinds",
			"/api/office-hours/calendar-feeds/*",
	};

	/**
	 * The frontend's own origins, exactly: the only pages whose calls may carry the session cookie (CORS with
	 * credentials). The bearer filter's CSRF check uses the same list. Only the dev and local profiles have a
	 * default (localhost); anywhere else it must be set, or the application does not start.
	 */
	@Value("${app.browser.allowed-origins}")
	private String[] browserAllowedOrigins;

	/**
	 * Moodle's two LTI steps, which the browser makes itself (the frontend's /lti/login and /lti/launch send it
	 * on with a 307): the platform's signed id_token and the state it carries are the proof, not a session.
	 */
	private static final String[] LTI_BROWSER_PATHS = {
			"/api/lti/login",
			"/api/lti/launch",
	};

	/**
	 * Signing in through an institution happens before anyone is signed in (see InstitutionLoginController); the
	 * login page first asks which institution logins are on, to show only buttons that work.
	 */
	private static final String[] INSTITUTION_LOGIN_PATHS = {
			"/api/auth/institution/providers",
			"/api/auth/institution/*/start",
			"/api/auth/institution/*/complete",
			"/api/auth/institution/*/dev-personas",
	};

	/** Office hours for people who came from Moodle, on the LTI launch's own session (ROLE_OFFICE_HOURS). */
	private static final String[] OFFICE_HOURS_PATHS = {
			"/api/office-hours/users/**",
			"/api/office-hours/session",
	};

	/**
	 * Sign-up and onboarding bind the new account to the caller's Firebase login, before any account or session
	 * exists. FirebaseBearerFilter grants REGISTERING here to a valid Firebase token whose sign-in has not been
	 * ended.
	 */
	private static final String[] PRE_ACCOUNT_PATHS = {
			"/api/auth/register/**",
			"/api/onboarding/**"
	};

	/**
	 * The browser calls the API itself, on the session cookie: CORS for the frontend's exact origins, with
	 * credentials. Everything is under /api, so one configuration covers it.
	 */
	@Bean
	CorsConfigurationSource corsConfigurationSource(Environment environment) {
		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();

		CorsConfiguration browser = new CorsConfiguration();
		if (environment.matchesProfiles("dev | local")) {
			browser.setAllowedOriginPatterns(DEV_CORS_ORIGIN_PATTERNS);
		} else {
			List<String> origins = Arrays.stream(browserAllowedOrigins).map(String::trim)
					.filter(origin -> !origin.isEmpty()).toList();
			if (origins.isEmpty()) {
				throw new IllegalStateException(
						"Set BROWSER_ALLOWED_ORIGINS (app.browser.allowed-origins) to the frontend's exact origins.");
			}
			browser.setAllowedOrigins(origins);
		}
		browser.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
		browser.setAllowedHeaders(List.of("Authorization", "Content-Type"));
		browser.setAllowCredentials(true);
		// The rate limiter's wait, and how a mentor recommendation was made (the recommendation screen reads them).
		// Content-Disposition: the browser saves a download under the backend's own file name, which a cross-origin
		// script can only read when it is exposed.
		browser.setExposedHeaders(List.of(RateLimitingFilter.RETRY_AFTER_HEADER, "X-Matching-Method",
				"X-Matching-Model", "X-Recommendation-Generated-At", HttpHeaders.CONTENT_DISPOSITION));
		source.registerCorsConfiguration("/api/**", browser);

		return source;
	}

	@Bean
	SecurityFilterChain securityFilterChain(
			HttpSecurity http,
			ObjectProvider<FirebaseBearerFilter> firebaseBearerFilter,
			@Value("${app.edition:}") String edition,
			@Value("${app.office-hours.enabled:false}") boolean officeHoursEnabled,
			JsonMapper jsonMapper) throws Exception {
		http
				.csrf(csrf -> csrf.disable())
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.authorizeHttpRequests(auth -> auth
						// The container's error page renders after a failure (an ERROR dispatch); asked for directly it
						// is
						// refused, so nobody can make it say anything.
						.requestMatchers(request -> request.getDispatcherType() == DispatcherType.REQUEST
								&& "/error".equals(request.getRequestURI()))
						.denyAll()
						.requestMatchers(PUBLIC_PATHS).permitAll()
						// Signing out works with a session that has already ended.
						.requestMatchers(HttpMethod.DELETE, "/api/auth/session").permitAll()
						// Office hours run on the LTI launch's session (ROLE_OFFICE_HOURS), which no Menton account
						// ever gets; /api/office-hours/me is a Menton account's own and needs only a sign-in.
						.requestMatchers(LTI_BROWSER_PATHS).permitAll()
						.requestMatchers(INSTITUTION_LOGIN_PATHS).permitAll()
						.requestMatchers(SIGNED_OUT_PATHS).permitAll()
						.requestMatchers(OFFICE_HOURS_PATHS).hasRole("OFFICE_HOURS")
						.requestMatchers(PRE_ACCOUNT_PATHS).hasRole("REGISTERING")
						// Every admin service checks AdminAccess itself; this is the second lock on the door.
						.requestMatchers("/api/admin/**").hasRole("ADMIN")
						.anyRequest().authenticated())
				// Nobody signed in is a 401, which the frontend reads as "start a session"; Spring's default here is
				// 403, which the browser could not tell from a refusal.
				.exceptionHandling(errors -> errors
						.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
				.cors(Customizer.withDefaults())
				// Not a bean: as one, Spring Boot would also register it as a servlet filter outside this chain.
				.addFilterBefore(new EditionPathFilter(Edition.parse(edition), jsonMapper), CorsFilter.class)
				// After sign-in, before authorization: it needs to know who is calling. Not a bean, as above.
				.addFilterAfter(new OfficeHoursComingSoonFilter(officeHoursEnabled, jsonMapper),
						AnonymousAuthenticationFilter.class);

		FirebaseBearerFilter bearerFilter = firebaseBearerFilter.getIfAvailable();
		if (bearerFilter != null) {
			http.addFilterBefore(bearerFilter, AnonymousAuthenticationFilter.class);
		}

		return http.build();
	}

}
