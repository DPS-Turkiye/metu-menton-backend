package com.dps.teknokent.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.requests.AcceptOfficeHoursSlotRequest;
import com.dps.teknokent.dto.requests.CancelOfficeHoursMeetingRequest;
import com.dps.teknokent.dto.requests.CreateOfficeHoursRequest;
import com.dps.teknokent.dto.requests.DecideOfficeHoursRequest;
import com.dps.teknokent.dto.requests.ReplyOfficeHoursRequest;
import com.dps.teknokent.dto.requests.UpdateOfficeHoursAvailabilityRequest;
import com.dps.teknokent.dto.responses.OfficeHoursAvailabilityResponse;
import com.dps.teknokent.dto.responses.OfficeHoursCourseResponse;
import com.dps.teknokent.dto.responses.OfficeHoursMeetingResponse;
import com.dps.teknokent.dto.responses.OfficeHoursPersonResponse;
import com.dps.teknokent.dto.responses.OfficeHoursRequestResponse;
import com.dps.teknokent.dto.responses.OfficeHoursSessionResponse;
import com.dps.teknokent.dto.responses.OfficeHoursSlotResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.OfficeHoursAvailabilityService;
import com.dps.teknokent.service.OfficeHoursBookingService;
import com.dps.teknokent.service.OfficeHoursCourseService;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** Office-hours data for people who came in through an LTI launch, on that launch's office-hours session. */
@RestController
@RequestMapping("/api/office-hours")
@RequiredArgsConstructor
@Tag(name = "Office hours")
public class OfficeHoursController {

	private final OfficeHoursCourseService courseService;
	private final OfficeHoursAvailabilityService availabilityService;
	private final OfficeHoursBookingService bookingService;

	/** Who the office-hours session belongs to, for the pages to name their own paths. */
	@GetMapping("/session")
	public OfficeHoursSessionResponse session() {
		return courseService.session(CurrentActor.officeHoursUser());
	}

	@GetMapping("/users/{userId}/courses/{courseId}")
	public OfficeHoursCourseResponse course(@PathVariable UUID userId, @PathVariable UUID courseId) {
		CurrentActor.requireOfficeHoursUser(userId);
		return courseService.courseFor(userId, courseId);
	}

	/** An academic's own office hours, for every course they teach; 403 for someone who is only a student. */
	@GetMapping("/users/{userId}/availability")
	public OfficeHoursAvailabilityResponse availability(@PathVariable UUID userId) {
		CurrentActor.requireOfficeHoursUser(userId);
		return availabilityService.find(userId);
	}

	@PutMapping("/users/{userId}/availability")
	public OfficeHoursAvailabilityResponse saveAvailability(@PathVariable UUID userId,
			@Valid @RequestBody UpdateOfficeHoursAvailabilityRequest request) {
		CurrentActor.requireOfficeHoursUser(userId);
		return availabilityService.update(userId, request);
	}

	private static final String COURSE = "/users/{userId}/courses/{courseId}";

	@GetMapping(COURSE + "/instructors")
	public List<OfficeHoursPersonResponse> instructors(@PathVariable UUID userId, @PathVariable UUID courseId) {
		CurrentActor.requireOfficeHoursUser(userId);
		return bookingService.instructors(userId, courseId);
	}

	/** The times a student can ask an academic of the course for. */
	@GetMapping(COURSE + "/instructors/{instructorId}/slots")
	public List<OfficeHoursSlotResponse> slots(@PathVariable UUID userId, @PathVariable UUID courseId,
			@PathVariable UUID instructorId) {
		CurrentActor.requireOfficeHoursUser(userId);
		return bookingService.slots(userId, courseId, instructorId);
	}

	@GetMapping(COURSE + "/requests")
	public List<OfficeHoursRequestResponse> requests(@PathVariable UUID userId, @PathVariable UUID courseId) {
		CurrentActor.requireOfficeHoursUser(userId);
		return bookingService.requests(userId, courseId);
	}

	@PostMapping(COURSE + "/requests")
	@ResponseStatus(HttpStatus.CREATED)
	public OfficeHoursRequestResponse createRequest(@PathVariable UUID userId, @PathVariable UUID courseId,
			@Valid @RequestBody CreateOfficeHoursRequest request) {
		CurrentActor.requireOfficeHoursUser(userId);
		return bookingService.create(userId, courseId, request);
	}

	@PostMapping(COURSE + "/requests/{requestId}/decision")
	public OfficeHoursRequestResponse decide(@PathVariable UUID userId, @PathVariable UUID courseId,
			@PathVariable UUID requestId, @Valid @RequestBody DecideOfficeHoursRequest decision) {
		CurrentActor.requireOfficeHoursUser(userId);
		return bookingService.decide(userId, courseId, requestId, decision);
	}

	@PostMapping(COURSE + "/requests/{requestId}/reply")
	public OfficeHoursRequestResponse reply(@PathVariable UUID userId, @PathVariable UUID courseId,
			@PathVariable UUID requestId, @Valid @RequestBody ReplyOfficeHoursRequest reply) {
		CurrentActor.requireOfficeHoursUser(userId);
		return bookingService.reply(userId, courseId, requestId, reply);
	}

	@PostMapping(COURSE + "/requests/{requestId}/accept-proposed")
	public OfficeHoursRequestResponse acceptProposed(@PathVariable UUID userId, @PathVariable UUID courseId,
			@PathVariable UUID requestId, @Valid @RequestBody AcceptOfficeHoursSlotRequest acceptance) {
		CurrentActor.requireOfficeHoursUser(userId);
		return bookingService.acceptProposedSlot(userId, courseId, requestId, acceptance);
	}

	@PostMapping(COURSE + "/requests/{requestId}/withdraw")
	public OfficeHoursRequestResponse withdraw(@PathVariable UUID userId, @PathVariable UUID courseId,
			@PathVariable UUID requestId) {
		CurrentActor.requireOfficeHoursUser(userId);
		return bookingService.withdraw(userId, courseId, requestId);
	}

	@PostMapping(COURSE + "/requests/{requestId}/cancel")
	public OfficeHoursRequestResponse cancel(@PathVariable UUID userId, @PathVariable UUID courseId,
			@PathVariable UUID requestId, @Valid @RequestBody CancelOfficeHoursMeetingRequest cancellation) {
		CurrentActor.requireOfficeHoursUser(userId);
		return bookingService.cancel(userId, courseId, requestId, cancellation);
	}

	@GetMapping(COURSE + "/meetings")
	public List<OfficeHoursMeetingResponse> meetings(@PathVariable UUID userId, @PathVariable UUID courseId) {
		CurrentActor.requireOfficeHoursUser(userId);
		return bookingService.upcomingMeetings(userId, courseId);
	}
}
