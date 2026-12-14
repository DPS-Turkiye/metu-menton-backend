package com.dps.teknokent.controller;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerSessionState;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.CoordinatorPeerMatchResponse;
import com.dps.teknokent.dto.responses.ProgramPeerSessionsResponse;
import com.dps.teknokent.security.AppUserPrincipal;
import com.dps.teknokent.service.CoordinatorPeerMatchService;

@WebMvcTest(CoordinatorPeerMatchController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "app.edition=ODTU")
class CoordinatorPeerMatchControllerTest {

	private static final UUID SIGNED_IN_ID = UUID.fromString("00000000-0000-0000-0000-0000000000c9");
	private static final UUID OTHER_ID = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID PROGRAM_ID = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private CoordinatorPeerMatchService coordinatorPeerMatchService;

	@Test
	void requiresAuthentication() throws Exception {
		mockMvc.perform(get("/api/coordinator/peer-matches")).andExpect(status().isUnauthorized());
		verifyNoInteractions(coordinatorPeerMatchService);
	}

	@Test
	void listsTheSignedInCoordinatorsMatchesWhateverActorIdIsSent() throws Exception {
		when(coordinatorPeerMatchService.list(SIGNED_IN_ID, PROGRAM_ID)).thenReturn(List.of(row()));

		mockMvc.perform(get("/api/coordinator/peer-matches")
				.param("programId", PROGRAM_ID.toString())
				.param("actorId", OTHER_ID.toString())
				.with(authentication(signedIn())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].mentee.name").value("Ayşe Yıldız"))
				.andExpect(jsonPath("$[0].sessions[0].state").value("HELD"));
	}

	@Test
	void withoutAProgramItAsksForEveryProgram() throws Exception {
		when(coordinatorPeerMatchService.list(SIGNED_IN_ID, null)).thenReturn(List.of());

		mockMvc.perform(get("/api/coordinator/peer-matches").with(authentication(signedIn())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(0));
	}

	private static UsernamePasswordAuthenticationToken signedIn() {
		return new UsernamePasswordAuthenticationToken(
				new AppUserPrincipal(SIGNED_IN_ID, "coordinator@peer-matches.test", UserRole.COORDINATOR,
						UserAccountStatus.APPROVED, "uid"),
				null, List.of());
	}

	private static CoordinatorPeerMatchResponse row() {
		return new CoordinatorPeerMatchResponse(
				UUID.randomUUID(), PROGRAM_ID, "Akran Mentörlüğü",
				new ProgramPeerSessionsResponse.Person(UUID.randomUUID(), "Mert Demir"),
				new ProgramPeerSessionsResponse.Person(UUID.randomUUID(), "Ayşe Yıldız"),
				PeerTopicCategory.CAREER_INTERNSHIP, PeerMeetingFormat.ONLINE,
				Instant.parse("2026-12-01T09:00:00Z"), false, null,
				List.of(new CoordinatorPeerMatchResponse.Session(UUID.randomUUID(),
						Instant.parse("2026-12-03T11:00:00Z"), 45, PeerSessionState.HELD)));
	}
}
