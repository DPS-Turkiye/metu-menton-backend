package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.OpenInterventionRequest;
import com.dps.teknokent.service.AdminInterventionService;

@WebMvcTest(AdminInterventionController.class)
@Import(SecurityConfig.class)
class AdminInterventionControllerTest {

	private static final UUID SIGNED_IN = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID FORGED = UUID.fromString("00000000-0000-0000-0000-0000000000f0");
	private static final UUID ID = UUID.fromString("40000000-0000-0000-0000-000000000001");

	@Autowired
	private MockMvc mockMvc;
	@MockitoBean
	private AdminInterventionService adminInterventionService;

	@Test
	void everyCallActsAsTheSignedInPersonAndNeverAsTheIdInTheRequest() throws Exception {
		mockMvc.perform(get("/api/admin/interventions").param("actorId", FORGED.toString())
				.with(signedInAs(SIGNED_IN, UserRole.ADMIN))).andExpect(status().isOk());
		mockMvc.perform(post("/api/admin/interventions").contentType(MediaType.APPLICATION_JSON)
				.content("{\"actorId\":\"" + FORGED + "\",\"mentorshipId\":\"" + ID
						+ "\",\"action\":\"Ara\",\"note\":\"\"}")
				.with(signedInAs(SIGNED_IN, UserRole.ADMIN))).andExpect(status().isCreated());
		mockMvc.perform(put("/api/admin/interventions/{id}/resolve", ID).contentType(MediaType.APPLICATION_JSON)
				.content("{\"actorId\":\"" + FORGED + "\"}")
				.with(signedInAs(SIGNED_IN, UserRole.ADMIN))).andExpect(status().isOk());

		verify(adminInterventionService).list(SIGNED_IN);
		verify(adminInterventionService).open(eq(SIGNED_IN), any(OpenInterventionRequest.class));
		verify(adminInterventionService).resolve(SIGNED_IN, ID);
	}

	// The browser never names the caller, so closing a follow-up arrives without a body.
	@Test
	void closesAFollowUpWithoutABody() throws Exception {
		mockMvc.perform(put("/api/admin/interventions/{id}/resolve", ID).with(signedInAs(SIGNED_IN, UserRole.ADMIN)))
				.andExpect(status().isOk());

		verify(adminInterventionService).resolve(SIGNED_IN, ID);
	}

	@Test
	void refusesACallerWithoutAnAccountSessionWhateverActorItNames() throws Exception {
		mockMvc.perform(put("/api/admin/interventions/{id}/resolve", ID).contentType(MediaType.APPLICATION_JSON)
				.content("{\"actorId\":\"" + FORGED + "\"}")
				.with(user("test-user").roles("ADMIN")))
				.andExpect(status().isUnauthorized());

		verifyNoInteractions(adminInterventionService);
	}
}
