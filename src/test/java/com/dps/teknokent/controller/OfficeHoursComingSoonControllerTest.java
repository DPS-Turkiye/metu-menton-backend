package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.service.OfficeHoursMeService;
import com.dps.teknokent.service.OfficeHoursStudentMeService;

/** Office Hours while it is "coming soon", through the real security chain (OfficeHoursComingSoonFilter). */
@WebMvcTest(OfficeHoursMeController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = { "app.edition=ODTU", "app.office-hours.enabled=false" })
class OfficeHoursComingSoonControllerTest {

	private static final String ACADEMICIANS = "/api/office-hours/me/academicians";
	private static final UUID CALLER = UUID.fromString("00000000-0000-0000-0000-00000000e001");

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private OfficeHoursMeService meService;
	@MockitoBean
	private OfficeHoursStudentMeService studentService;

	@Test
	void tellsAStudentItIsNotOpenYetAndAsksTheServiceNothing() throws Exception {
		mockMvc.perform(get(ACADEMICIANS).with(signedInAs(CALLER, UserRole.MENTEE)))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("OFFICE_HOURS_COMING_SOON"));
		verifyNoInteractions(studentService);
	}

	@Test
	void stillAnswersTheAdmin() throws Exception {
		when(studentService.academicians(CALLER)).thenReturn(List.of());
		mockMvc.perform(get(ACADEMICIANS).with(signedInAs(CALLER, UserRole.ADMIN)))
				.andExpect(status().isOk());
	}

	@Test
	void asksASignedOutCallerToSignIn() throws Exception {
		mockMvc.perform(get(ACADEMICIANS)).andExpect(status().isUnauthorized());
	}

	// The filter answers before any controller: a program's academics tab is closed to its coordinator too.
	@Test
	void closesAProgramsAcademicsToItsCoordinator() throws Exception {
		mockMvc.perform(get("/api/coordinator/programs/{id}/academics", UUID.randomUUID())
				.with(signedInAs(CALLER, UserRole.COORDINATOR)))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("OFFICE_HOURS_COMING_SOON"));
	}

	@Test
	void asksASignedOutCallerOfTheLaunchSessionToSignIn() throws Exception {
		mockMvc.perform(get("/api/office-hours/session")).andExpect(status().isUnauthorized());
	}
}
