package com.dps.teknokent.controller;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.domain.ParticipantActivityFilter;
import com.dps.teknokent.domain.ProgramParticipantRole;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.ProgramStatisticsService;
import com.dps.teknokent.util.Downloads;
import com.dps.teknokent.util.ProgramStatisticsExport;
import com.dps.teknokent.util.SessionsExport;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/coordinator/programs/{id}/statistics")
@RequiredArgsConstructor
@Tag(name = "Program statistics")
public class ProgramStatisticsController {

	private final ProgramStatisticsService programStatisticsService;

	@GetMapping
	public ProgramStatisticsResponse statistics(
			@PathVariable UUID id,
			@RequestParam(required = false) UUID actorId) {
		return programStatisticsService.statistics(CurrentActor.resolve(actorId), id);
	}

	@GetMapping("/export")
	public ResponseEntity<byte[]> export(
			@PathVariable UUID id,
			@RequestParam(defaultValue = "XLSX") SessionsExport.Format format,
			@RequestParam(required = false) @Nullable ProgramParticipantRole role,
			@RequestParam(defaultValue = "ALL") ParticipantActivityFilter activity,
			@RequestParam(required = false) UUID actorId) {
		ProgramStatisticsResponse report = programStatisticsService.filteredStatistics(
				CurrentActor.resolve(actorId), id, role, activity);
		return Downloads.attachment(
				ProgramStatisticsExport.write(report, format),
				ProgramStatisticsExport.filename(programStatisticsService.today(), format),
				SessionsExport.contentType(format));
	}
}
