package com.dps.teknokent.controller;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.requests.AddProgramMentorRequest;
import com.dps.teknokent.dto.requests.AddProgramStartupRequest;
import com.dps.teknokent.dto.requests.CreateProgramRequest;
import com.dps.teknokent.dto.requests.DecideProgramMembershipRequest;
import com.dps.teknokent.dto.requests.SetActiveProgramRequest;
import com.dps.teknokent.dto.requests.SetProgramStatusRequest;
import com.dps.teknokent.dto.responses.MemberProgramEventResponse;
import com.dps.teknokent.dto.responses.OrganizationProgramsResponse;
import com.dps.teknokent.dto.responses.ProgramDetailResponse;
import com.dps.teknokent.dto.responses.ProgramInvitationResponse;
import com.dps.teknokent.dto.responses.ProgramNameResponse;
import com.dps.teknokent.dto.responses.ProgramResponse;
import com.dps.teknokent.dto.responses.ProgramWeekResponse;
import com.dps.teknokent.dto.responses.StudentProgramKindsResponse;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.ProgramCalendarService;
import com.dps.teknokent.service.ProgramService;
import com.dps.teknokent.service.ProgramWeekService;
import com.dps.teknokent.service.StudentProgramLookup;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/programs")
@RequiredArgsConstructor
@Tag(name = "Programs")
public class ProgramController {

	private final ProgramService programService;
	private final ProgramCalendarService programCalendarService;
	private final ProgramWeekService programWeekService;
	private final StudentProgramLookup studentProgramLookup;

	@GetMapping
	public List<ProgramResponse> list(@RequestParam(required = false) UUID actorId) {
		return programService.list(CurrentActor.resolve(actorId));
	}

	/** Which kinds of student program run, read by ODTÜ's sign-up form before anyone is signed in. No names. */
	@GetMapping("/student-kinds")
	public StudentProgramKindsResponse studentKinds() {
		return studentProgramLookup.runningKinds();
	}

	/**
	 * Names only, for the signup picker — a founder choosing their program has no
	 * account yet, so this cannot be gated on a role. See ProgramService#listNames.
	 */
	@GetMapping("/names")
	public List<ProgramNameResponse> names() {
		return programService.listNames();
	}

	/**
	 * The caller's own organization's programs. Separate from {@link #list}, which
	 * serves coordinators and mentors the global list; a startup sees only its own
	 * assignments and never the roster of a program it belongs to.
	 */
	@GetMapping("/mine")
	public OrganizationProgramsResponse mine(@RequestParam(required = false) UUID actorId) {
		return programService.listForOrganization(CurrentActor.resolve(actorId));
	}

	/** Events and deadlines of the programs the caller's startup is in, or the caller mentors in. */
	@GetMapping("/events")
	public List<MemberProgramEventResponse> events(
			@RequestParam Instant from,
			@RequestParam Instant to,
			@RequestParam(required = false) UUID actorId) {
		UUID resolved = CurrentActor.resolve(actorId);
		if (resolved == null) {
			throw new InvalidRequestException("actorId is required");
		}
		return programCalendarService.eventsFor(resolved, from, to);
	}

	/** "Bu hafta" on Süreç: the running week of the caller's program and its syllabus phases in that week. */
	@GetMapping("/mine/this-week")
	public ProgramWeekResponse thisWeek(
			@RequestParam(required = false) UUID programId,
			@RequestParam(required = false) UUID actorId) {
		UUID resolved = CurrentActor.resolve(actorId);
		if (resolved == null) {
			throw new InvalidRequestException("actorId is required");
		}
		return programWeekService.thisWeek(resolved, programId);
	}

	@PutMapping("/mine/active")
	public OrganizationProgramsResponse setActiveProgram(@Valid @RequestBody SetActiveProgramRequest request) {
		return programService.setActiveProgram(CurrentActor.resolve(request.actorId()), request.programId());
	}

	@GetMapping("/invitations")
	public List<ProgramInvitationResponse> invitations(@RequestParam(required = false) UUID actorId) {
		return programService.listInvitations(CurrentActor.resolve(actorId));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public ProgramResponse create(@Valid @RequestBody CreateProgramRequest request) {
		return programService.create(CurrentActor.resolve(request.actorId()), request.name());
	}

	@GetMapping("/{id}")
	public ProgramDetailResponse findById(
			@PathVariable UUID id,
			@RequestParam(required = false) UUID actorId) {
		return programService.findDetail(CurrentActor.resolve(actorId), id);
	}

	@PutMapping("/{id}/status")
	public ProgramResponse setStatus(
			@PathVariable UUID id,
			@Valid @RequestBody SetProgramStatusRequest request) {
		return programService.setStatus(CurrentActor.resolve(request.actorId()), id, request.status());
	}

	@PostMapping("/{id}/startups")
	@ResponseStatus(HttpStatus.CREATED)
	public ProgramResponse addStartup(
			@PathVariable UUID id,
			@Valid @RequestBody AddProgramStartupRequest request) {
		return programService.addStartup(CurrentActor.resolve(request.actorId()), id, request.organizationId());
	}

	@DeleteMapping("/{id}/startups/{organizationId}")
	public ProgramResponse removeStartup(
			@PathVariable UUID id,
			@PathVariable UUID organizationId,
			@RequestParam(required = false) UUID actorId) {
		return programService.removeStartup(CurrentActor.resolve(actorId), id, organizationId);
	}

	@PostMapping("/{id}/mentors")
	@ResponseStatus(HttpStatus.CREATED)
	public ProgramResponse inviteMentor(
			@PathVariable UUID id,
			@Valid @RequestBody AddProgramMentorRequest request) {
		return programService.inviteMentor(CurrentActor.resolve(request.actorId()), id, request.mentorId());
	}

	@PostMapping("/{id}/mentor-requests")
	@ResponseStatus(HttpStatus.CREATED)
	public ProgramResponse requestToJoin(
			@PathVariable UUID id,
			@RequestParam(required = false) UUID actorId) {
		return programService.requestToJoin(CurrentActor.resolve(actorId), id);
	}

	@PostMapping("/{id}/mentor-requests/{mentorId}/decide")
	public ProgramResponse decideMentorRequest(
			@PathVariable UUID id,
			@PathVariable UUID mentorId,
			@Valid @RequestBody DecideProgramMembershipRequest request) {
		return programService.decideMentorRequest(
				CurrentActor.resolve(request.actorId()),
				id,
				mentorId,
				Boolean.TRUE.equals(request.accepted()));
	}

	@PostMapping("/{id}/invitations/decide")
	public ProgramInvitationResponse decideInvitation(
			@PathVariable UUID id,
			@Valid @RequestBody DecideProgramMembershipRequest request) {
		return programService.decideInvitation(
				CurrentActor.resolve(request.actorId()),
				id,
				Boolean.TRUE.equals(request.accepted()));
	}
}
