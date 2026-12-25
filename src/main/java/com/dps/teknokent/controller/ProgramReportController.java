package com.dps.teknokent.controller;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.PeerSessionState;
import com.dps.teknokent.dto.responses.AdminOverviewResponse;
import com.dps.teknokent.dto.responses.ManagementDetailResponse;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse;
import com.dps.teknokent.dto.responses.PageResponse;
import com.dps.teknokent.dto.responses.ProgramCancelledSessionsResponse;
import com.dps.teknokent.dto.responses.ProgramMeetingFeedbackResponse;
import com.dps.teknokent.dto.responses.ProgramMeetingRatingsResponse;
import com.dps.teknokent.dto.responses.ProgramPeerSessionDetailResponse;
import com.dps.teknokent.dto.responses.ProgramPeerSessionsResponse;
import com.dps.teknokent.dto.responses.ProgramSessionsResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.ManagementDetailService;
import com.dps.teknokent.service.ManagementSummaryService;
import com.dps.teknokent.service.ProgramPeerSessionService;
import com.dps.teknokent.service.ProgramReportService;
import com.dps.teknokent.util.Downloads;
import com.dps.teknokent.util.ManagementDetailExport;
import com.dps.teknokent.util.ManagementSummaryExport;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.PeerSessionsExport;
import com.dps.teknokent.util.SessionsExport;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/coordinator/programs/{id}")
@RequiredArgsConstructor
@Tag(name = "Program report")
public class ProgramReportController {

	private final ProgramReportService programReportService;
	private final ProgramPeerSessionService programPeerSessionService;
	private final ManagementSummaryService managementSummaryService;
	private final ManagementDetailService managementDetailService;

	@GetMapping("/report")
	public AdminOverviewResponse report(
			@PathVariable UUID id,
			@RequestParam(required = false) UUID actorId) {
		return programReportService.report(CurrentActor.resolve(actorId), id);
	}

	/**
	 * Yönetim özeti: the program's totals for a month or its whole semester, and for the one before. {@code from} and
	 * {@code to} as for {@code /sessions}, at most a year apart. No names and no ids of people.
	 */
	@GetMapping("/management-summary")
	public ManagementSummaryResponse managementSummary(
			@PathVariable UUID id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) UUID actorId) {
		return managementSummaryService.summary(CurrentActor.resolve(actorId), id, from, to);
	}

	/** The same totals as a file to pass on, in the language asked for. */
	@GetMapping("/management-summary/export")
	public ResponseEntity<byte[]> exportManagementSummary(
			@PathVariable UUID id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "TR") AppLanguage language,
			@RequestParam(defaultValue = "XLSX") ManagementSummaryExport.Format format,
			@RequestParam(required = false) UUID actorId) {
		ManagementSummaryResponse summary = managementSummaryService.summary(CurrentActor.resolve(actorId), id, from,
				to);
		return Downloads.attachment(
				ManagementSummaryExport.write(summary, language, format, LocalDate.now(MeetingSlotTimes.APP_ZONE)),
				ManagementSummaryExport.filename(summary, language, format), format.contentType());
	}

	/** Who is behind the summary's sessions and tasks, by name: its own file, never part of the summary's. */
	@GetMapping("/management-detail/export")
	public ResponseEntity<byte[]> exportManagementDetail(
			@PathVariable UUID id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "TR") AppLanguage language,
			@RequestParam(required = false) UUID actorId) {
		ManagementDetailResponse detail = managementDetailService.detail(CurrentActor.resolve(actorId), id, from, to);
		return Downloads.attachment(ManagementDetailExport.write(detail, language),
				ManagementDetailExport.filename(detail, language), ManagementDetailExport.CONTENT_TYPE);
	}

	/** {@code from} is an inclusive day in the app's time zone; without it every held meeting counts. */
	@GetMapping("/meeting-ratings")
	public ProgramMeetingRatingsResponse meetingRatings(
			@PathVariable UUID id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) UUID actorId) {
		return programReportService.meetingRatings(CurrentActor.resolve(actorId), id, from);
	}

	/** Who rated whom on the meetings {@code /meeting-ratings} counts, newest first; at most 50 a page. */
	@GetMapping("/meeting-feedback")
	public PageResponse<ProgramMeetingFeedbackResponse> meetingFeedback(
			@PathVariable UUID id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size,
			@RequestParam(required = false) UUID actorId) {
		return programReportService.meetingFeedback(CurrentActor.resolve(actorId), id, from, page, size);
	}

	/** {@code from} and {@code to} are inclusive days in the app's time zone; the current month without them. */
	@GetMapping("/sessions")
	public ProgramSessionsResponse sessions(
			@PathVariable UUID id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) UUID actorId) {
		return programReportService.sessions(CurrentActor.resolve(actorId), id, from, to);
	}

	/** Peer sessions called off in the range, with who, when, why and whether late; same days as {@code /sessions}. */
	@GetMapping("/cancelled-sessions")
	public ProgramCancelledSessionsResponse cancelledSessions(
			@PathVariable UUID id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) UUID actorId) {
		return programReportService.cancelledSessions(CurrentActor.resolve(actorId), id, from, to);
	}

	@GetMapping("/sessions/export")
	public ResponseEntity<byte[]> exportSessions(
			@PathVariable UUID id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "XLSX") SessionsExport.Format format,
			@RequestParam(required = false) UUID actorId) {
		ProgramSessionsResponse report = programReportService.sessions(CurrentActor.resolve(actorId), id, from, to);
		return Downloads.attachment(SessionsExport.write(report, format), SessionsExport.filename(report, format),
				SessionsExport.contentType(format));
	}

	/**
	 * One row per peer session, latest first; {@code from} and {@code to} as for {@code /sessions}, the other filters
	 * optional. At most 100 rows a page.
	 */
	@GetMapping("/peer-sessions")
	public ProgramPeerSessionsResponse peerSessions(
			@PathVariable UUID id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) UUID mentorId,
			@RequestParam(required = false) UUID menteeId,
			@RequestParam(required = false) PeerSessionState state,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size,
			@RequestParam(required = false) UUID actorId) {
		return programPeerSessionService.sessions(CurrentActor.resolve(actorId), id,
				new ProgramPeerSessionService.Filter(from, to, mentorId, menteeId, state), page, size);
	}

	/** One peer session of the program, and where its meeting report stands for the caller (Görüşme detayı). */
	@GetMapping("/peer-sessions/{meetingId}")
	public ProgramPeerSessionDetailResponse peerSession(@PathVariable UUID id, @PathVariable UUID meetingId,
			@RequestParam(required = false) UUID actorId) {
		return programPeerSessionService.session(CurrentActor.resolve(actorId), id, meetingId);
	}

	/** Every row {@code /peer-sessions} would list with these filters, as one file. */
	@GetMapping("/peer-sessions/export")
	public ResponseEntity<byte[]> exportPeerSessions(
			@PathVariable UUID id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) UUID mentorId,
			@RequestParam(required = false) UUID menteeId,
			@RequestParam(required = false) PeerSessionState state,
			@RequestParam(defaultValue = "XLSX") SessionsExport.Format format,
			@RequestParam(required = false) UUID actorId) {
		ProgramPeerSessionsResponse report = programPeerSessionService.allSessions(CurrentActor.resolve(actorId), id,
				new ProgramPeerSessionService.Filter(from, to, mentorId, menteeId, state));
		return Downloads.attachment(PeerSessionsExport.write(report, format),
				PeerSessionsExport.filename(report, format), SessionsExport.contentType(format));
	}
}
