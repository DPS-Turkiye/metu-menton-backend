package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.IskurSummaryAccess;
import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerSessionCancelCategory;
import com.dps.teknokent.domain.PeerSessionState;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.dto.responses.ManagementDetailResponse;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse;
import com.dps.teknokent.dto.responses.PageResponse;
import com.dps.teknokent.dto.responses.ProgramCancelledSessionsResponse;
import com.dps.teknokent.dto.responses.ProgramPeerSessionsResponse;
import com.dps.teknokent.service.ManagementDetailService;
import com.dps.teknokent.service.ManagementSummaryService;
import com.dps.teknokent.service.ProgramPeerSessionService;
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

	@MockitoBean
	private ProgramPeerSessionService programPeerSessionService;

	@MockitoBean
	private ManagementSummaryService managementSummaryService;

	@MockitoBean
	private ManagementDetailService managementDetailService;

	@Test
	void theManagementSummaryGoesToTheSignedInCallerForTheDaysAsked() throws Exception {
		String path = "/api/coordinator/programs/" + PROGRAM + "/management-summary";
		LocalDate from = LocalDate.of(2026, 12, 1);
		LocalDate to = LocalDate.of(2026, 12, 31);
		when(managementSummaryService.summary(ACTOR, PROGRAM, from, to))
				.thenReturn(new ManagementSummaryResponse(new ManagementSummaryResponse.Period(PROGRAM, "Güz", from, to,
						to, false, null, IskurSummaryAccess.NOT_IN_PROGRAM, null), null));

		mockMvc.perform(get(path).param("from", "2026-12-01").param("to", "2026-12-31"))
				.andExpect(status().isUnauthorized());
		verifyNoInteractions(managementSummaryService);

		mockMvc.perform(get(path).with(signedInAs(ACTOR)).param("from", "2026-12-01").param("to", "2026-12-31"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.period.countedTo").value("2026-12-31"))
				.andExpect(jsonPath("$.period.iskurAccess").value("NOT_IN_PROGRAM"));
	}

	@Test
	void theManagementSummaryIsAlsoAFileInTheLanguageAskedFor() throws Exception {
		String path = "/api/coordinator/programs/" + PROGRAM + "/management-summary/export";
		LocalDate from = LocalDate.of(2026, 12, 1);
		LocalDate to = LocalDate.of(2026, 12, 31);
		when(managementSummaryService.summary(ACTOR, PROGRAM, from, to))
				.thenReturn(new ManagementSummaryResponse(new ManagementSummaryResponse.Period(PROGRAM, "Güz", from, to,
						to, false, null, IskurSummaryAccess.NOT_IN_PROGRAM, null), null));

		mockMvc.perform(get(path).param("from", "2026-12-01").param("to", "2026-12-31"))
				.andExpect(status().isUnauthorized());
		verifyNoInteractions(managementSummaryService);

		mockMvc.perform(get(path).with(signedInAs(ACTOR)).param("from", "2026-12-01").param("to", "2026-12-31"))
				.andExpect(status().isOk())
				.andExpect(header().string("Content-Disposition",
						containsString("yonetim-ozeti-2026-12-01-2026-12-31.xlsx")));
		mockMvc.perform(get(path).with(signedInAs(ACTOR)).param("from", "2026-12-01").param("to", "2026-12-31")
				.param("language", "EN").param("format", "PDF"))
				.andExpect(status().isOk())
				.andExpect(header().string("Content-Type", "application/pdf"))
				.andExpect(header().string("Content-Disposition",
						containsString("management-summary-2026-12-01-2026-12-31.pdf")));
	}

	@Test
	void theDetailListIsAFileOfItsOwnInTheLanguageAskedFor() throws Exception {
		String path = "/api/coordinator/programs/" + PROGRAM + "/management-detail/export";
		LocalDate from = LocalDate.of(2026, 12, 1);
		LocalDate to = LocalDate.of(2026, 12, 31);
		when(managementDetailService.detail(ACTOR, PROGRAM, from, to))
				.thenReturn(new ManagementDetailResponse(from, to, List.of(), null));

		mockMvc.perform(get(path).param("from", "2026-12-01").param("to", "2026-12-31"))
				.andExpect(status().isUnauthorized());
		verifyNoInteractions(managementDetailService);

		mockMvc.perform(get(path).with(signedInAs(ACTOR)).param("from", "2026-12-01").param("to", "2026-12-31"))
				.andExpect(status().isOk())
				.andExpect(header().string("Content-Disposition",
						containsString("detay-listesi-2026-12-01-2026-12-31.xlsx")));
		mockMvc.perform(get(path).with(signedInAs(ACTOR)).param("from", "2026-12-01").param("to", "2026-12-31")
				.param("language", "EN"))
				.andExpect(header().string("Content-Disposition",
						containsString("detail-list-2026-12-01-2026-12-31.xlsx")));
		verifyNoInteractions(managementSummaryService);
	}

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

	@Test
	void thePeerSessionsGoToTheSignedInCallerWithEveryFilterAndThePage() throws Exception {
		String path = "/api/coordinator/programs/" + PROGRAM + "/peer-sessions";
		UUID mentor = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
		UUID mentee = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
		LocalDate from = LocalDate.of(2026, 12, 1);
		LocalDate to = LocalDate.of(2026, 12, 31);
		ProgramPeerSessionService.Filter filter = new ProgramPeerSessionService.Filter(from, to, mentor, mentee,
				PeerSessionState.NO_SHOW);
		when(programPeerSessionService.sessions(ACTOR, PROGRAM, filter, 2, 10))
				.thenReturn(new ProgramPeerSessionsResponse(PROGRAM, from, to, PageResponse.of(List.of(
						new ProgramPeerSessionsResponse.Row(UUID.fromString("00000000-0000-0000-0000-0000000000f2"),
								Instant.parse("2026-12-10T11:00:00Z"), 45, PeerMeetingFormat.ONLINE,
								PeerTopicCategory.CAREER_INTERNSHIP,
								new ProgramPeerSessionsResponse.Person(mentor, "Zeynep Demir"),
								new ProgramPeerSessionsResponse.Person(mentee, "Mehmet Kaya"),
								PeerSessionState.NO_SHOW, null)),
						2, 10, 21), List.of(), List.of()));

		mockMvc.perform(get(path).with(signedInAs(ACTOR)).param("from", "2026-12-01").param("to", "2026-12-31")
				.param("mentorId", mentor.toString()).param("menteeId", mentee.toString())
				.param("state", "NO_SHOW").param("page", "2").param("size", "10"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.sessions.content[0].state").value("NO_SHOW"))
				.andExpect(jsonPath("$.sessions.content[0].mentee.name").value("Mehmet Kaya"))
				.andExpect(jsonPath("$.sessions.totalPages").value(3));
		mockMvc.perform(get(path).with(signedInAs(ACTOR)).param("state", "SOMETHING"))
				.andExpect(status().isBadRequest());
		verify(programPeerSessionService).sessions(ACTOR, PROGRAM, filter, 2, 10);
	}

	@Test
	void thePeerSessionsExportIsAFileOfEveryMatchingRow() throws Exception {
		String path = "/api/coordinator/programs/" + PROGRAM + "/peer-sessions/export";
		LocalDate from = LocalDate.of(2026, 12, 1);
		LocalDate to = LocalDate.of(2026, 12, 31);
		when(programPeerSessionService.allSessions(eq(ACTOR), eq(PROGRAM),
				eq(new ProgramPeerSessionService.Filter(from, to, null, null, null))))
				.thenReturn(new ProgramPeerSessionsResponse(PROGRAM, from, to, PageResponse.of(List.of(), 0, 1, 0),
						List.of(),
						List.of()));

		mockMvc.perform(get(path).with(signedInAs(ACTOR)).param("from", "2026-12-01").param("to", "2026-12-31")
				.param("format", "CSV"))
				.andExpect(status().isOk())
				.andExpect(header().string("Content-Disposition",
						containsString("akran-gorusmeleri-2026-12-01-2026-12-31.csv")));
		verifyNoInteractions(programReportService);
		verify(programPeerSessionService, never()).sessions(eq(ACTOR),
				eq(PROGRAM), any(), anyInt(), anyInt());
	}
}
