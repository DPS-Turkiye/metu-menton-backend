package com.dps.teknokent.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.requests.CreateMeetingRequest;
import com.dps.teknokent.dto.requests.InviteMeetingGuestRequest;
import com.dps.teknokent.dto.requests.SubmitMeetingFeedbackRequest;
import com.dps.teknokent.dto.requests.UpdateMeetingRequest;
import com.dps.teknokent.dto.responses.MeetingFeedbackResponse;
import com.dps.teknokent.dto.responses.MeetingResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.MeetingService;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/meetings")
@RequiredArgsConstructor
@Tag(name = "Meetings")
public class MeetingController {

	private final MeetingService meetingService;

	/**
	 * The caller's own meetings as a mentor ({@code mentorId}), or a startup's ({@code organizationId}) for its team
	 * and staff. The caller is always the signed-in account; {@code actorId} is ignored.
	 */
	@GetMapping
	public List<MeetingResponse> findAll(
			@RequestParam(required = false) UUID organizationId,
			@RequestParam(required = false) UUID mentorId,
			@RequestParam(required = false) UUID actorId) {
		return meetingService.findAll(CurrentActor.resolve(actorId), organizationId, mentorId);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public MeetingResponse create(
			@RequestParam(required = false) UUID actorId,
			@Valid @RequestBody CreateMeetingRequest request) {
		return meetingService.create(CurrentActor.resolve(actorId), request);
	}

	/** The author is the signed-in caller; {@code authorId} is ignored. */
	@PostMapping("/{id}/feedback")
	@ResponseStatus(HttpStatus.CREATED)
	public MeetingFeedbackResponse submitFeedback(
			@PathVariable UUID id,
			@RequestParam(required = false) UUID authorId,
			@Valid @RequestBody SubmitMeetingFeedbackRequest request) {
		return meetingService.submitFeedback(id, CurrentActor.resolve(authorId), request);
	}

	/** The ids, among these meetings, that the caller has already rated: one call for the home page's list. */
	@GetMapping("/feedback")
	public List<UUID> ratedMeetingIds(
			@RequestParam List<UUID> meetingIds,
			@RequestParam(required = false) UUID authorId) {
		return meetingService.ratedMeetingIds(meetingIds, CurrentActor.resolve(authorId));
	}

	/** 204 until the caller has rated the meeting. */
	@GetMapping("/{id}/feedback")
	public ResponseEntity<MeetingFeedbackResponse> findFeedback(
			@PathVariable UUID id, @RequestParam(required = false) UUID authorId) {
		return meetingService.findFeedback(id, CurrentActor.resolve(authorId))
				.map(ResponseEntity::ok)
				.orElseGet(() -> ResponseEntity.noContent().build());
	}

	/**
	 * The mentor confirms the meeting was held; only confirmed meetings count in the program's sessions report.
	 * The mentor is the signed-in caller; {@code mentorId} is ignored.
	 */
	@PostMapping("/{id}/held")
	public MeetingResponse confirmHeld(@PathVariable UUID id, @RequestParam(required = false) UUID mentorId) {
		return meetingService.confirmHeld(id, CurrentActor.resolve(mentorId), true);
	}

	@DeleteMapping("/{id}/held")
	public MeetingResponse undoHeld(@PathVariable UUID id, @RequestParam(required = false) UUID mentorId) {
		return meetingService.confirmHeld(id, CurrentActor.resolve(mentorId), false);
	}

	/** The mentor marks that the mentee did not come; the mentor is the signed-in caller. */
	@PostMapping("/{id}/no-show")
	public MeetingResponse markNoShow(@PathVariable UUID id, @RequestParam(required = false) UUID mentorId) {
		return meetingService.markNoShow(id, CurrentActor.resolve(mentorId), true);
	}

	@DeleteMapping("/{id}/no-show")
	public MeetingResponse undoNoShow(@PathVariable UUID id, @RequestParam(required = false) UUID mentorId) {
		return meetingService.markNoShow(id, CurrentActor.resolve(mentorId), false);
	}

	/**
	 * The caller is always the signed-in account; {@code actorId} is ignored.
	 */
	@PatchMapping("/{id}")
	public MeetingResponse update(
			@PathVariable UUID id,
			@RequestParam(required = false) UUID actorId,
			@Valid @RequestBody UpdateMeetingRequest request) {
		return meetingService.update(id, CurrentActor.resolve(actorId), request);
	}

	@GetMapping("/{id}/room")
	public List<MeetingResponse> findRoom(@PathVariable UUID id, @RequestParam(required = false) UUID actorId) {
		return meetingService.findRoom(id, CurrentActor.resolve(actorId));
	}

	@PostMapping("/{id}/guests")
	@ResponseStatus(HttpStatus.CREATED)
	public MeetingResponse inviteGuest(
			@PathVariable UUID id,
			@RequestParam(required = false) UUID actorId,
			@RequestBody InviteMeetingGuestRequest request) {
		return meetingService.inviteGuest(id, CurrentActor.resolve(actorId), request);
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(@PathVariable UUID id, @RequestParam(required = false) UUID actorId) {
		meetingService.deleteRoom(id, CurrentActor.resolve(actorId));
	}
}
