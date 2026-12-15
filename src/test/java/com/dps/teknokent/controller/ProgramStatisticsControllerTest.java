package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.ParticipantActivityFilter;
import com.dps.teknokent.domain.ProgramParticipantRole;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.MentorLoad;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.MentoringActivity;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.ParticipantRow;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.RequestCounts;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.SessionCounts;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.Summary;
import com.dps.teknokent.service.ProgramStatisticsService;

@WebMvcTest(ProgramStatisticsController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "app.edition=ODTU")
class ProgramStatisticsControllerTest {

	private static final UUID ACTOR = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID PROGRAM = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-0000000000b1");

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private ProgramStatisticsService programStatisticsService;

	private final ProgramStatisticsResponse sample = new ProgramStatisticsResponse(
			PROGRAM,
			new Summary(1, 0, 1, 2, 1, 0, 1, 0, 1, 1, 0, 45),
			List.of(new ParticipantRow(
					USER,
					"Mentor Alpha",
					"mentor@example.invalid",
					"Computer Engineering",
					ProgramParticipantRole.PEER_MENTOR,
					new RequestCounts(2, 1, 0, 1, 0),
					new SessionCounts(1, 1, 0, 45),
					new MentoringActivity(0, 2),
					Instant.parse("2026-12-10T10:00:00Z"),
					new MentorLoad(1, 3, 1, true))));

	@Test
	void statisticsRequireSignInAndReturnTheSignedInCallersProgramReport() throws Exception {
		String path = "/api/coordinator/programs/" + PROGRAM + "/statistics";
		when(programStatisticsService.statistics(ACTOR, PROGRAM)).thenReturn(sample);

		mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
		verifyNoInteractions(programStatisticsService);

		mockMvc.perform(get(path).with(signedInAs(ACTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.programId").value(PROGRAM.toString()))
				.andExpect(jsonPath("$.summary.totalParticipants").value(1))
				.andExpect(jsonPath("$.participants[0].fullName").value("Mentor Alpha"))
				.andExpect(jsonPath("$.participants[0].role").value("PEER_MENTOR"))
				.andExpect(jsonPath("$.participants[0].mentoring.sessionsTaken").value(0))
				.andExpect(jsonPath("$.participants[0].mentoring.sessionsGiven").value(2))
				.andExpect(jsonPath("$.participants[0].mentorLoad.activeMentees").value(1));
		verify(programStatisticsService).statistics(ACTOR, PROGRAM);
	}

	@Test
	void exportRequiresSignInAndReturnsAttachmentWithNoSniffAndSafeHeaders() throws Exception {
		String path = "/api/coordinator/programs/" + PROGRAM + "/statistics/export";
		when(programStatisticsService.filteredStatistics(ACTOR, PROGRAM, null, ParticipantActivityFilter.ALL))
				.thenReturn(sample);
		when(programStatisticsService.today()).thenReturn(LocalDate.of(2026, 12, 11));

		mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
		verifyNoInteractions(programStatisticsService);

		mockMvc.perform(get(path).with(signedInAs(ACTOR)))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
						"attachment; filename=\"istatistikler-2026-12-11.xlsx\"; "
								+ "filename*=UTF-8''istatistikler-2026-12-11.xlsx"))
				.andExpect(header().string(HttpHeaders.CONTENT_TYPE,
						"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));

		mockMvc.perform(get(path).param("format", "CSV").with(signedInAs(ACTOR)))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
						"attachment; filename=\"istatistikler-2026-12-11.csv\"; "
								+ "filename*=UTF-8''istatistikler-2026-12-11.csv"))
				.andExpect(header().string("X-Content-Type-Options", "nosniff"))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store, private"));
	}

	@Test
	void exportPassesTheRoleAndActivityFilterToTheService() throws Exception {
		String path = "/api/coordinator/programs/" + PROGRAM + "/statistics/export";
		when(programStatisticsService.filteredStatistics(
				ACTOR, PROGRAM, ProgramParticipantRole.PEER_MENTOR, ParticipantActivityFilter.NOT_GIVING))
				.thenReturn(sample);
		when(programStatisticsService.today()).thenReturn(LocalDate.of(2026, 12, 14));

		mockMvc.perform(get(path)
				.param("format", "CSV")
				.param("role", "PEER_MENTOR")
				.param("activity", "NOT_GIVING")
				.with(signedInAs(ACTOR)))
				.andExpect(status().isOk());

		verify(programStatisticsService).filteredStatistics(
				ACTOR, PROGRAM, ProgramParticipantRole.PEER_MENTOR, ParticipantActivityFilter.NOT_GIVING);
	}

	@Test
	void exportRefusesAnUnknownActivityFilter() throws Exception {
		mockMvc.perform(get("/api/coordinator/programs/" + PROGRAM + "/statistics/export")
				.param("activity", "SOMETHING")
				.with(signedInAs(ACTOR)))
				.andExpect(status().isBadRequest());
		verifyNoInteractions(programStatisticsService);
	}
}
