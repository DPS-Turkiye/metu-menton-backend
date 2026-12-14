package com.dps.teknokent.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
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
import com.dps.teknokent.dto.requests.CreatePeerHandMatchRequest;
import com.dps.teknokent.dto.responses.CoordinatorPeerMatchResponse;
import com.dps.teknokent.dto.responses.MentorAvailabilitySlotResponse;
import com.dps.teknokent.dto.responses.PeerHandMatchCandidatesResponse;
import com.dps.teknokent.dto.responses.PeerHandMatchResponse;
import com.dps.teknokent.dto.responses.ProgramPeerSessionsResponse;
import com.dps.teknokent.security.AppUserPrincipal;
import com.dps.teknokent.service.CoordinatorPeerHandMatchService;
import com.dps.teknokent.service.CoordinatorPeerMatchService;

@WebMvcTest(CoordinatorPeerMatchController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "app.edition=ODTU")
class CoordinatorPeerMatchControllerTest {

	private static final UUID SIGNED_IN_ID = UUID.fromString("00000000-0000-0000-0000-0000000000c9");
	private static final UUID OTHER_ID = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID PROGRAM_ID = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
	private static final UUID STUDENT_ID = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final UUID MENTOR_ID = UUID.fromString("00000000-0000-0000-0000-0000000000d2");
	private static final UUID SLOT_ID = UUID.fromString("00000000-0000-0000-0000-0000000000d3");

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private CoordinatorPeerMatchService coordinatorPeerMatchService;

	@MockitoBean
	private CoordinatorPeerHandMatchService coordinatorPeerHandMatchService;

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

	@Test
	void theCandidatesAndTheSlotsAreTheSignedInCoordinators() throws Exception {
		when(coordinatorPeerHandMatchService.candidates(SIGNED_IN_ID, PROGRAM_ID)).thenReturn(
				new PeerHandMatchCandidatesResponse(List.of(PeerTopicCategory.CAREER_INTERNSHIP),
						List.of(new PeerHandMatchCandidatesResponse.Student(STUDENT_ID, "Ayşe Yıldız", null, 0, 0)),
						List.of()));
		when(coordinatorPeerHandMatchService.slots(SIGNED_IN_ID, PROGRAM_ID, MENTOR_ID, STUDENT_ID)).thenReturn(
				List.of(new MentorAvailabilitySlotResponse(SLOT_ID, Instant.parse("2026-12-20T09:00:00Z"), 45, false)));

		mockMvc.perform(get("/api/coordinator/peer-matches/candidates").param("programId", PROGRAM_ID.toString())
				.param("actorId", OTHER_ID.toString()).with(authentication(signedIn())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.students[0].fullName").value("Ayşe Yıldız"));
		mockMvc.perform(get("/api/coordinator/peer-matches/slots").param("programId", PROGRAM_ID.toString())
				.param("mentorId", MENTOR_ID.toString()).param("studentId", STUDENT_ID.toString())
				.with(authentication(signedIn())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value(SLOT_ID.toString()));
		mockMvc.perform(get("/api/coordinator/peer-matches/candidates").with(authentication(signedIn())))
				.andExpect(status().isBadRequest());
	}

	@Test
	void aMatchIsMadeAsTheSignedInCoordinatorWithAValidBody() throws Exception {
		when(coordinatorPeerHandMatchService.match(eq(SIGNED_IN_ID), any(CreatePeerHandMatchRequest.class)))
				.thenReturn(new PeerHandMatchResponse(UUID.randomUUID(), UUID.randomUUID(),
						Instant.parse("2026-12-20T09:00:00Z")));
		String valid = """
				{"actorId":"%s","programId":"%s","studentId":"%s","mentorId":"%s","category":"CAREER_INTERNSHIP",
				"slotId":"%s","note":"Not","override":false}
				""".formatted(OTHER_ID, PROGRAM_ID, STUDENT_ID, MENTOR_ID, SLOT_ID);

		mockMvc.perform(post("/api/coordinator/peer-matches").contentType(MediaType.APPLICATION_JSON).content(valid))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(post("/api/coordinator/peer-matches").with(authentication(signedIn()))
				.contentType(MediaType.APPLICATION_JSON).content(valid))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.proposedAt").value("2026-12-20T09:00:00Z"));
		mockMvc.perform(post("/api/coordinator/peer-matches").with(authentication(signedIn()))
				.contentType(MediaType.APPLICATION_JSON)
				.content(valid.replace("\"category\":\"CAREER_INTERNSHIP\",", "")))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/coordinator/peer-matches").with(authentication(signedIn()))
				.contentType(MediaType.APPLICATION_JSON)
				.content(valid.replace("\"Not\"", "\"" + "x".repeat(501) + "\"")))
				.andExpect(status().isBadRequest());

		verify(coordinatorPeerHandMatchService).match(eq(SIGNED_IN_ID), any(CreatePeerHandMatchRequest.class));
	}

	@Test
	void aMatchIsEndedAsTheSignedInCoordinatorWithAnOptionalReason() throws Exception {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-0000000000e1");
		String path = "/api/coordinator/peer-matches/" + requestId + "/end";

		mockMvc.perform(post(path).param("actorId", OTHER_ID.toString()).with(authentication(signedIn()))
				.contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Yanlış eşleşme\"}"))
				.andExpect(status().isNoContent());
		mockMvc.perform(post(path).with(authentication(signedIn()))).andExpect(status().isNoContent());
		mockMvc.perform(post(path).with(authentication(signedIn())).contentType(MediaType.APPLICATION_JSON)
				.content("{\"reason\":\"" + "x".repeat(501) + "\"}"))
				.andExpect(status().isBadRequest());

		verify(coordinatorPeerHandMatchService).end(SIGNED_IN_ID, requestId, "Yanlış eşleşme");
		verify(coordinatorPeerHandMatchService).end(SIGNED_IN_ID, requestId, null);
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
				Instant.parse("2026-12-01T09:00:00Z"), false, null, false, null,
				List.of(new CoordinatorPeerMatchResponse.Session(UUID.randomUUID(),
						Instant.parse("2026-12-03T11:00:00Z"), 45, PeerSessionState.HELD)));
	}
}
