package com.dps.teknokent.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.RealtimeTokenResponse;
import com.dps.teknokent.security.AppUserPrincipal;
import com.dps.teknokent.service.RealtimeTokenService;

@WebMvcTest(RealtimeTokenController.class)
@Import(SecurityConfig.class)
class RealtimeTokenControllerTest {

	private static final UUID USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000201");
	private static final UUID SOMEONE_ELSE = UUID.fromString("00000000-0000-0000-0000-000000000299");
	private static final UUID OTHER_TEAM = UUID.fromString("00000000-0000-0000-0000-000000000199");
	private static final Instant SIGNED_IN_AT = Instant.parse("2026-11-08T08:15:30.123Z");

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private RealtimeTokenService realtimeTokenService;

	@Test
	void issuesATokenForTheCallersOwnSignIn() throws Exception {
		when(realtimeTokenService.issueForOwnTeam(USER_ID, SIGNED_IN_AT))
				.thenReturn(new RealtimeTokenResponse("token", SIGNED_IN_AT.plusSeconds(60)));

		mockMvc.perform(post("/api/realtime/token").with(authentication(signedIn())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.token").value("token"));
	}

	// The browser calls this directly: a body naming another person or team must not buy a token for them.
	@Test
	void ignoresAnyoneElseNamedInTheBody() throws Exception {
		when(realtimeTokenService.issueForOwnTeam(USER_ID, SIGNED_IN_AT))
				.thenReturn(new RealtimeTokenResponse("token", SIGNED_IN_AT.plusSeconds(60)));

		mockMvc.perform(post("/api/realtime/token")
				.with(authentication(signedIn()))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"userId": "%s", "organizationId": "%s", "signedInAt": "2030-01-01T00:00:00Z"}
						""".formatted(SOMEONE_ELSE, OTHER_TEAM)))
				.andExpect(status().isOk());

		verify(realtimeTokenService).issueForOwnTeam(USER_ID, SIGNED_IN_AT);
	}

	@Test
	void issuesNothingWithoutAnAccountSession() throws Exception {
		mockMvc.perform(post("/api/realtime/token")
				.with(user("someone"))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"userId": "%s", "organizationId": "%s"}
						""".formatted(SOMEONE_ELSE, OTHER_TEAM)))
				.andExpect(status().isForbidden());

		verifyNoInteractions(realtimeTokenService);
	}

	@Test
	void issuesNothingSignedOut() throws Exception {
		mockMvc.perform(post("/api/realtime/token")).andExpect(status().isUnauthorized());

		verifyNoInteractions(realtimeTokenService);
	}

	private static UsernamePasswordAuthenticationToken signedIn() {
		return UsernamePasswordAuthenticationToken.authenticated(new AppUserPrincipal(
				USER_ID, "ayse@startup.com", UserRole.MENTEE, Set.of(UserRole.MENTEE), UserAccountStatus.APPROVED,
				"uid-1", SIGNED_IN_AT), "firebase", List.of());
	}

}
