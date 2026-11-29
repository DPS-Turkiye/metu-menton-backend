package com.dps.teknokent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import com.dps.teknokent.filter.RateLimitingFilter;

class SecurityConfigTest {

	private static final String FRONTEND = "https://menton.com.tr";

	private final SecurityConfig config = new SecurityConfig();

	@BeforeEach
	void trustedFrontend() {
		ReflectionTestUtils.setField(config, "browserAllowedOrigins", new String[] { FRONTEND });
	}

	@Test
	void devAndLocalProfilesOpenEveryPathToLocalhostOnlyAndWithCredentials() {
		for (String profile : List.of("dev", "local")) {
			CorsConfiguration cors = corsFor(profile).getCorsConfiguration(request("/api/programs"));

			assertThat(cors.checkOrigin("http://localhost:3000")).isEqualTo("http://localhost:3000");
			assertThat(cors.checkOrigin("http://127.0.0.1:5173")).isEqualTo("http://127.0.0.1:5173");
			assertThat(cors.checkOrigin("https://evil.example")).isNull();
			assertThat(cors.getAllowCredentials()).isTrue();
			assertThat(cors.getAllowedMethods()).contains("PUT", "PATCH", "DELETE");
			assertThat(cors.getExposedHeaders()).contains(RateLimitingFilter.RETRY_AFTER_HEADER);
		}
	}

	// The browser calls the API itself on its session cookie: CORS with credentials, for the frontend's exact
	// origin only, on every API path.
	@Test
	void outsideDevEveryApiPathAnswersOnlyTheFrontendsOriginWithCredentials() {
		CorsConfigurationSource source = corsFor("prod");

		for (String path : List.of("/api/auth/session", "/api/programs", "/api/documents",
				"/api/coordinator/programs/41/attendance", "/api/admin/users")) {
			CorsConfiguration cors = source.getCorsConfiguration(request(path));

			assertThat(cors.checkOrigin(FRONTEND)).as(path).isEqualTo(FRONTEND);
			assertThat(cors.checkOrigin("https://evil.example")).as(path).isNull();
			assertThat(cors.checkOrigin("https://mail.menton.com.tr")).as(path).isNull();
			assertThat(cors.checkOrigin("http://localhost:3000")).as(path).isNull();
			assertThat(cors.getAllowCredentials()).isTrue();
			assertThat(cors.getAllowedMethods()).contains("GET", "POST", "PUT", "PATCH", "DELETE");
			assertThat(cors.getAllowedHeaders()).containsExactly("Authorization", "Content-Type");
			assertThat(cors.getExposedHeaders()).contains(RateLimitingFilter.RETRY_AFTER_HEADER, "X-Matching-Method",
					"X-Matching-Model", "X-Recommendation-Generated-At", "Content-Disposition");
		}
		assertThat(source.getCorsConfiguration(request("/ws"))).isNull();
	}

	// Without them no browser could call the API, and a localhost default would let any local page in.
	@Test
	void outsideDevItRefusesToStartWithoutTheFrontendsOrigins() {
		for (String[] origins : List.of(new String[0], new String[] { "", " " })) {
			ReflectionTestUtils.setField(config, "browserAllowedOrigins", origins);

			assertThatThrownBy(() -> corsFor("prod")).isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("BROWSER_ALLOWED_ORIGINS");
			assertThat(corsFor("dev").getCorsConfiguration(request("/api/programs"))
					.checkOrigin("http://localhost:3000")).isEqualTo("http://localhost:3000");
		}
	}

	private CorsConfigurationSource corsFor(String profile) {
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles(profile);
		return config.corsConfigurationSource(environment);
	}

	private static MockHttpServletRequest request(String path) {
		return new MockHttpServletRequest("GET", path);
	}
}
