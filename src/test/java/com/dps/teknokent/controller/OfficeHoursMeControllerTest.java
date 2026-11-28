package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.OfficeHoursRequestAction;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.AnswerOfficeHoursRequest;
import com.dps.teknokent.dto.requests.CreateMentonOfficeHoursRequest;
import com.dps.teknokent.dto.requests.UpdateOfficeHoursProfileRequest;
import com.dps.teknokent.dto.responses.OfficeHoursProfileResponse;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.service.OfficeHoursMeService;
import com.dps.teknokent.service.OfficeHoursStudentMeService;

@WebMvcTest(OfficeHoursMeController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "app.edition=ODTU")
class OfficeHoursMeControllerTest {

	private static final OfficeHoursProfileResponse.Details NO_DETAILS = new OfficeHoursProfileResponse.Details(null,
			List.of(), List.of(), List.of(), null);
	private static final OfficeHoursProfileResponse.Emails BOTH_EMAILS = new OfficeHoursProfileResponse.Emails(true,
			true);

	private static final UUID ACTOR = UUID.fromString("00000000-0000-0000-0000-00000000d001");
	private static final UUID REQUEST = UUID.fromString("00000000-0000-0000-0000-00000000d002");

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private OfficeHoursMeService meService;
	@MockitoBean
	private OfficeHoursStudentMeService studentService;

	@Test
	void answersForTheSignedInAccountWhateverActorTheRequestNames() throws Exception {
		when(meService.profile(ACTOR))
				.thenReturn(new OfficeHoursProfileResponse(true, "A-204", null, null, NO_DETAILS, BOTH_EMAILS));

		mockMvc.perform(get("/api/office-hours/me/profile").param("actorId", REQUEST.toString())
				.with(signedInAs(ACTOR, UserRole.ACADEMICIAN)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.listed").value(true))
				.andExpect(jsonPath("$.defaultPlace").value("A-204"));
	}

	// Only a Menton account's own session names the person; a login without one acts for nobody.
	@Test
	void refusesCallersWithoutAnAccountSessionWhateverActorTheyName() throws Exception {
		UsernamePasswordAuthenticationToken notAnAccount = new UsernamePasswordAuthenticationToken("someone", null,
				List.of(new SimpleGrantedAuthority("ROLE_ACADEMICIAN")));
		mockMvc.perform(get("/api/office-hours/me/inbox").param("actorId", ACTOR.toString())
				.with(authentication(notAnAccount)))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/office-hours/me/academicians").param("actorId", ACTOR.toString())
				.with(authentication(notAnAccount)))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/office-hours/me/inbox").param("actorId", ACTOR.toString()))
				.andExpect(status().isUnauthorized());
		verifyNoInteractions(meService, studentService);
	}

	@Test
	void saysNotFoundForSomeoneOdtuDoesNotBack() throws Exception {
		when(meService.inbox(ACTOR)).thenThrow(new ResourceNotFoundException("Office hours not found."));

		mockMvc.perform(get("/api/office-hours/me/inbox").with(signedInAs(ACTOR, UserRole.ACADEMICIAN)))
				.andExpect(status().isNotFound());
	}

	@Test
	void refusesAnOnlineLinkThatIsNotAWebAddress() throws Exception {
		mockMvc.perform(put("/api/office-hours/me/profile").with(signedInAs(ACTOR, UserRole.ACADEMICIAN))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"listed\":true,\"onlineLink\":\"javascript:alert(1)\"}"))
				.andExpect(status().isBadRequest());
		verifyNoInteractions(meService);
	}

	@Test
	void savesTheProfile() throws Exception {
		when(meService.saveProfile(eq(ACTOR), any()))
				.thenReturn(new OfficeHoursProfileResponse(true, null, "https://meet.example/x", null, NO_DETAILS,
						BOTH_EMAILS));

		mockMvc.perform(put("/api/office-hours/me/profile").with(signedInAs(ACTOR, UserRole.ACADEMICIAN))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"listed\":true,\"onlineLink\":\"https://meet.example/x\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.onlineLink").value("https://meet.example/x"));
		verify(meService).saveProfile(ACTOR,
				new UpdateOfficeHoursProfileRequest(true, null, "https://meet.example/x", null, null, null));
	}

	@Test
	void refusesMoreThanThreeOfferedTimes() throws Exception {
		String time = "\"2026-11-24T11:00:00Z\"";
		mockMvc.perform(post("/api/office-hours/me/requests/{id}/decision", REQUEST)
				.with(signedInAs(ACTOR, UserRole.ACADEMICIAN))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"action\":\"PROPOSE_TIMES\",\"times\":[" + String.join(",", time, time, time, time)
						+ "]}"))
				.andExpect(status().isBadRequest());
		verifyNoInteractions(meService);
	}

	@Test
	void passesTheAnswerOn() throws Exception {
		mockMvc.perform(post("/api/office-hours/me/requests/{id}/decision", REQUEST)
				.with(signedInAs(ACTOR, UserRole.ACADEMICIAN))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"action\":\"ACCEPT\",\"time\":\"2026-11-24T11:00:00Z\"}"))
				.andExpect(status().isOk());
		verify(meService).answer(ACTOR, REQUEST, new AnswerOfficeHoursRequest(OfficeHoursRequestAction.ACCEPT,
				Instant.parse("2026-11-24T11:00:00Z"), null, null));
	}

	@Test
	void aStudentsRequestNeedsATitleAndATimeAndAnswersCreated() throws Exception {
		String academician = UUID.randomUUID().toString();
		mockMvc.perform(post("/api/office-hours/me/requests").with(signedInAs(ACTOR, UserRole.ACADEMICIAN))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"academicianId\":\"" + academician + "\",\"startsAt\":\"2026-11-24T11:00:00Z\"}"))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/office-hours/me/requests").with(signedInAs(ACTOR, UserRole.ACADEMICIAN))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"academicianId\":\"" + academician + "\",\"title\":\"Staj\"}"))
				.andExpect(status().isBadRequest());
		verifyNoInteractions(studentService);

		mockMvc.perform(post("/api/office-hours/me/requests").with(signedInAs(ACTOR, UserRole.ACADEMICIAN))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"academicianId\":\"" + academician
						+ "\",\"startsAt\":\"2026-11-24T14:00:00+03:00\",\"title\":\"Staj\"}"))
				.andExpect(status().isCreated());
		verify(studentService).request(ACTOR, new CreateMentonOfficeHoursRequest(UUID.fromString(academician),
				Instant.parse("2026-11-24T11:00:00Z"), "Staj", null));
	}
}
