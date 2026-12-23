package com.dps.teknokent.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.security.AppUserPrincipal;
import com.dps.teknokent.security.SessionTokenService;
import com.dps.teknokent.service.AppUserService;

@WebMvcTest(AuthSessionController.class)
@Import({ SecurityConfig.class, AuthSessionControllerTest.Sessions.class })
class AuthSessionControllerTest {

	private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-000000000811");
	private static final Instant SIGNED_IN_AT = Instant.parse("2026-11-28T09:59:00Z");

	@TestConfiguration
	static class Sessions {
		@Bean
		SessionTokenService sessionTokenService() {
			return new SessionTokenService("a-test-signing-key-of-at-least-32-bytes!", Duration.ofHours(12),
					Clock.systemUTC());
		}
	}

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private SessionTokenService sessions;
	@MockitoBean
	private AppUserService users;

	private static UsernamePasswordAuthenticationToken signedIn() {
		return new UsernamePasswordAuthenticationToken(new AppUserPrincipal(USER, "ayse@startup.com",
				UserRole.MENTEE, java.util.Set.of(UserRole.MENTEE), UserAccountStatus.APPROVED, "uid-1",
				SIGNED_IN_AT), null, List.of());
	}

	@Test
	void tradesAFirebaseSignInForTheSessionCookie() throws Exception {
		String cookie = mockMvc.perform(post("/api/auth/session")
				.with(authentication(signedIn()))
				.header("Authorization", "Bearer firebase-id-token"))
				.andExpect(status().isNoContent())
				.andReturn().getResponse().getHeader("Set-Cookie");

		assertThat(cookie).contains("HttpOnly", "Secure", "SameSite=Lax", "Path=/").doesNotContain("Max-Age");
		String token = cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
		SessionTokenService.SessionClaims claims = sessions.verify(token).orElseThrow();
		assertThat(claims.userId()).isEqualTo(USER);
		assertThat(claims.signedInAt()).isEqualTo(SIGNED_IN_AT);
		verify(users).recordSeen(USER);
	}

	@Test
	void aFailedActivityStampDoesNotStopTheSignIn() throws Exception {
		doThrow(new QueryTimeoutException("slow")).when(users).recordSeen(USER);

		mockMvc.perform(post("/api/auth/session")
				.with(authentication(signedIn()))
				.header("Authorization", "Bearer firebase-id-token"))
				.andExpect(status().isNoContent())
				.andExpect(header().exists("Set-Cookie"));
	}

	@Test
	void rememberMeKeepsTheCookieAfterTheBrowserCloses() throws Exception {
		String cookie = mockMvc.perform(post("/api/auth/session")
				.with(authentication(signedIn()))
				.header("Authorization", "Bearer firebase-id-token")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"remember\": true}"))
				.andExpect(status().isNoContent())
				.andReturn().getResponse().getHeader("Set-Cookie");

		assertThat(cookie).contains("Max-Age=43200");
	}

	// A session must not renew itself: only a Firebase sign-in buys one.
	@Test
	void aSessionCannotBuyItselfANewOne() throws Exception {
		mockMvc.perform(post("/api/auth/session").with(authentication(signedIn())))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void onlyABearerHeaderCountsAsAFirebaseSignIn() throws Exception {
		mockMvc.perform(post("/api/auth/session")
				.with(authentication(signedIn()))
				.header("Authorization", "Basic c2VydmljZTpwYXNz"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void notRememberingKeepsTheCookieToTheBrowserSession() throws Exception {
		String cookie = mockMvc.perform(post("/api/auth/session")
				.with(authentication(signedIn()))
				.header("Authorization", "Bearer firebase-id-token")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"remember\": false}"))
				.andExpect(status().isNoContent())
				.andReturn().getResponse().getHeader("Set-Cookie");

		assertThat(cookie).doesNotContain("Max-Age");
	}

	@Test
	void withoutASigningKeyThereAreNoSessionsToStart() throws Exception {
		AuthSessionController controller = new AuthSessionController(
				new SessionTokenService("", Duration.ofHours(12), Clock.systemUTC()), users);
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.addHeader("Authorization", "Bearer firebase-id-token");

		assertThatThrownBy(() -> controller.start(request, null))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						refused -> assertThat(refused.getStatusCode().value()).isEqualTo(503));
	}

	@Test
	void signingOutClearsTheCookieForAnyone() throws Exception {
		String cookie = mockMvc.perform(delete("/api/auth/session"))
				.andExpect(status().isNoContent())
				.andReturn().getResponse().getHeader("Set-Cookie");

		assertThat(cookie).startsWith(SessionTokenService.COOKIE_NAME + "=;").contains("Max-Age=0");
	}
}
