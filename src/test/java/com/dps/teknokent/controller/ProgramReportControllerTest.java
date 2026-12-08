package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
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
import com.dps.teknokent.domain.PeerSessionCancelCategory;
import com.dps.teknokent.dto.responses.ProgramCancelledSessionsResponse;
import com.dps.teknokent.service.ProgramReportService;

@WebMvcTest(ProgramReportController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "app.edition=ODTU")
class ProgramReportControllerTest {

	private static final UUID ACTOR = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID PROGRAM = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private ProgramReportService programReportService;

	@Test
	void theCancelledSessionsOfAProgramGoToTheSignedInCallerForTheDaysAsked() throws Exception {
		String path = "/api/coordinator/programs/" + PROGRAM + "/cancelled-sessions";
		LocalDate from = LocalDate.of(2026, 12, 1);
		LocalDate to = LocalDate.of(2026, 12, 31);
		UUID meeting = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
		when(programReportService.cancelledSessions(ACTOR, PROGRAM, from, to))
				.thenReturn(new ProgramCancelledSessionsResponse(PROGRAM, from, to, List.of(
						new ProgramCancelledSessionsResponse.Row(meeting, Instant.parse("2026-12-10T11:00:00Z"), 45,
								"Zeynep Demir", "Mehmet Kaya", Instant.parse("2026-12-10T08:00:00Z"),
								"Mehmet Kaya", PeerSessionCancelCategory.EXAM_OR_CLASS, "Vize", true))));

		mockMvc.perform(get(path).param("from", "2026-12-01").param("to", "2026-12-31"))
				.andExpect(status().isUnauthorized());
		verifyNoInteractions(programReportService);

		mockMvc.perform(get(path).with(signedInAs(ACTOR)).param("from", "2026-12-01").param("to", "2026-12-31"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.sessions[0].meetingId").value(meeting.toString()))
				.andExpect(jsonPath("$.sessions[0].category").value("EXAM_OR_CLASS"))
				.andExpect(jsonPath("$.sessions[0].note").value("Vize"))
				.andExpect(jsonPath("$.sessions[0].late").value(true));
		verify(programReportService).cancelledSessions(ACTOR, PROGRAM, from, to);
	}
}
