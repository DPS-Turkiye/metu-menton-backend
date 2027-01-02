package com.dps.teknokent.controller;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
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

import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreatePeerMentoringRequest;
import com.dps.teknokent.dto.requests.PeerCancellationRequest;
import com.dps.teknokent.dto.requests.PeerRecordingConsentRequest;
import com.dps.teknokent.dto.requests.PeerSessionCancellationRequest;
import com.dps.teknokent.dto.requests.ProposePeerSessionTimeRequest;
import com.dps.teknokent.dto.requests.SavePeerMentorIntakeRequest;
import com.dps.teknokent.dto.requests.SavePeerMentorProfileDraftRequest;
import com.dps.teknokent.dto.requests.SavePeerMentorProfileRequest;
import com.dps.teknokent.dto.responses.AppointmentResponse;
import com.dps.teknokent.dto.responses.MeetingAssistantShareResponse;
import com.dps.teknokent.dto.responses.MentorAvailabilitySlotResponse;
import com.dps.teknokent.dto.responses.PeerCategoryCountResponse;
import com.dps.teknokent.dto.responses.PeerMenteeProfileResponse;
import com.dps.teknokent.dto.responses.PeerMentorCardResponse;
import com.dps.teknokent.dto.responses.PeerMentorDetailResponse;
import com.dps.teknokent.dto.responses.PeerMentorMatchResponse;
import com.dps.teknokent.dto.responses.PeerMentorProfileDraftResponse;
import com.dps.teknokent.dto.responses.PeerMentorProfileResponse;
import com.dps.teknokent.dto.responses.PeerMentoringRequestResponse;
import com.dps.teknokent.dto.responses.PeerRequestWindowResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.PeerAppointmentService;
import com.dps.teknokent.service.PeerCancellationService;
import com.dps.teknokent.service.PeerMeetingProposalService;
import com.dps.teknokent.service.PeerMentorDraftService;
import com.dps.teknokent.service.PeerMentoringService;
import com.dps.teknokent.service.PeerRecordingService;
import com.dps.teknokent.service.StudentProfileCompletionService;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** Peer mentoring for ODTÜ students (the student workspace's Akran Mentörlüğü). */
@RestController
@RequestMapping("/api/peer-mentoring")
@RequiredArgsConstructor
@Tag(name = "Peer mentoring")
public class PeerMentoringController {

	private final PeerMentoringService peerMentoringService;
	private final PeerAppointmentService peerAppointmentService;
	private final PeerRecordingService peerRecordingService;
	private final PeerCancellationService peerCancellationService;
	private final PeerMentorDraftService peerMentorDraftService;
	private final PeerMeetingProposalService peerMeetingProposalService;
	private final StudentProfileCompletionService studentProfileCompletionService;

	/** {@code subTopic} keeps the mentors offering it; {@code availableThisWeek} those with a free slot this week. */
	@GetMapping("/mentors")
	public List<PeerMentorCardResponse> mentors(
			@RequestParam(required = false) UUID actorId,
			@RequestParam(required = false) PeerTopicCategory category,
			@RequestParam(required = false) String q,
			@RequestParam(required = false) String subTopic,
			@RequestParam(defaultValue = "false") boolean availableThisWeek) {
		return peerMentoringService.mentors(CurrentActor.resolve(actorId), category, q, subTopic, availableThisWeek);
	}

	/** "Bana uygun mentoru bul": up to five mentors for one topic, best first; nothing is stored. */
	@GetMapping("/match")
	public PeerMentorMatchResponse match(
			@RequestParam PeerTopicCategory category,
			@RequestParam(defaultValue = "") List<String> subTopics,
			@RequestParam(defaultValue = "false") boolean thisWeek) {
		return peerMentoringService.match(CurrentActor.requireSignedIn(), category, subTopics, thisWeek);
	}

	/** One peer mentor of the student's program, for their profile page; 404 for anyone the directory doesn't list. */
	@GetMapping("/mentors/{mentorId}")
	public PeerMentorDetailResponse mentor(@PathVariable UUID mentorId, @RequestParam(required = false) UUID actorId) {
		return peerMentoringService.mentor(CurrentActor.resolve(actorId), mentorId);
	}

	/** The free times a student may pick for the first meeting with one of their program's peer mentors. */
	@GetMapping("/mentors/{mentorId}/slots")
	public List<MentorAvailabilitySlotResponse> slots(
			@PathVariable UUID mentorId,
			@RequestParam(required = false) UUID actorId) {
		return peerMentoringService.slots(CurrentActor.resolve(actorId), mentorId);
	}

	/** Mentors per category active in the student's program (Keşfet's category cards). */
	@GetMapping("/mentor-counts")
	public List<PeerCategoryCountResponse> mentorCounts(@RequestParam(required = false) UUID actorId) {
		return peerMentoringService.mentorCounts(CurrentActor.resolve(actorId));
	}

	/** {@code as=MENTOR}: the categories of the programs the caller mentors in; the student's program's otherwise. */
	@GetMapping("/categories")
	public List<PeerTopicCategory> categories(
			@RequestParam(required = false) UUID actorId,
			@RequestParam(name = "as", required = false) UserRole side) {
		return peerMentoringService.categories(CurrentActor.resolve(actorId),
				side == UserRole.MENTOR ? UserRole.MENTOR : UserRole.MENTEE);
	}

	/** Whether the student may send requests now, so the pages can say so before the form. */
	@GetMapping("/request-window")
	public PeerRequestWindowResponse requestWindow() {
		return peerMentoringService.requestWindow(CurrentActor.requireSignedIn());
	}

	/** {@code as=MENTOR} for the requests a peer mentor received; the student's own requests otherwise. */
	@GetMapping("/requests")
	public List<PeerMentoringRequestResponse> requests(
			@RequestParam(required = false) UUID actorId,
			@RequestParam(name = "as", required = false) UserRole side) {
		return peerMentoringService.requests(CurrentActor.resolve(actorId),
				side == UserRole.MENTOR ? UserRole.MENTOR : UserRole.MENTEE);
	}

	/** One student who asked the signed-in peer mentor, as Profilim says they are shared; 404 for anyone else. */
	@GetMapping("/mentees/{menteeId}")
	public PeerMenteeProfileResponse mentee(@PathVariable UUID menteeId, @RequestParam(required = false) UUID actorId) {
		return studentProfileCompletionService.forPeerMentor(CurrentActor.resolve(actorId), menteeId);
	}

	/** The meetings booked on the student's peer requests, as mentee and as mentor, soonest first. */
	@GetMapping("/appointments")
	public List<AppointmentResponse> appointments(@RequestParam(required = false) UUID actorId) {
		return peerAppointmentService.appointments(CurrentActor.resolve(actorId));
	}

	/** Either student ends an accepted peer mentoring; the sessions still to come are cancelled with it. */
	@PostMapping("/requests/{requestId}/cancellation")
	public PeerMentoringRequestResponse cancelMentoring(
			@PathVariable UUID requestId,
			@Valid @RequestBody(required = false) @Nullable PeerCancellationRequest request,
			@RequestParam(required = false) UUID actorId) {
		return peerCancellationService.cancelMentoring(CurrentActor.resolve(actorId), requestId,
				request == null ? null : request.reason());
	}

	/** The mentor's times the pair may still meet in, for "Başka saat öner"; free for both students. */
	@GetMapping("/requests/{requestId}/proposals/slots")
	public List<MentorAvailabilitySlotResponse> proposalSlots(
			@PathVariable UUID requestId,
			@RequestParam(required = false) UUID actorId) {
		return peerMeetingProposalService.slotsFor(CurrentActor.resolve(actorId), requestId);
	}

	/**
	 * "Başka saat öner": either student of an accepted match proposes one of the mentor's free times for its session;
	 * the other student confirms it through the meeting proposals.
	 */
	@PostMapping("/requests/{requestId}/proposals")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void proposeSessionTime(
			@PathVariable UUID requestId,
			@Valid @RequestBody ProposePeerSessionTimeRequest request,
			@RequestParam(required = false) UUID actorId) {
		peerMeetingProposalService.suggest(CurrentActor.resolve(actorId), requestId, request.slotId());
	}

	/** Either student cancels one session of theirs before it starts, with a reason category; the mentoring goes on. */
	@PostMapping("/appointments/{meetingId}/cancellation")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void cancelSession(
			@PathVariable UUID meetingId,
			@Valid @RequestBody PeerSessionCancellationRequest request,
			@RequestParam(required = false) UUID actorId) {
		peerCancellationService.cancelSession(CurrentActor.resolve(actorId), meetingId, request.category(),
				request.note());
	}

	/** The caller's consent to record a session of theirs; the bot is sent only when both people have agreed. */
	@PutMapping("/appointments/{meetingId}/recording-consent")
	public AppointmentResponse.Recording setRecordingConsent(
			@PathVariable UUID meetingId,
			@Valid @RequestBody PeerRecordingConsentRequest request,
			@RequestParam(required = false) UUID actorId) {
		return peerRecordingService.setConsent(CurrentActor.resolve(actorId), meetingId, request.consent());
	}

	/** Either person sends the recording bot out of the session at once; what it heard until then is kept. */
	@PostMapping("/appointments/{meetingId}/recording/stop")
	public AppointmentResponse.Recording stopRecording(
			@PathVariable UUID meetingId,
			@RequestParam(required = false) UUID actorId) {
		return peerRecordingService.stop(CurrentActor.resolve(actorId), meetingId);
	}

	/** Either person deletes the session's recording; the other sees that it was deleted. */
	@DeleteMapping("/appointments/{meetingId}/recording")
	public AppointmentResponse.Recording deleteRecording(
			@PathVariable UUID meetingId,
			@RequestParam(required = false) UUID actorId) {
		return peerRecordingService.delete(CurrentActor.resolve(actorId), meetingId);
	}

	/** A recorded session's transcript and AI meeting report, for its two people only. */
	@GetMapping("/appointments/{meetingId}/recording")
	public MeetingAssistantShareResponse recording(
			@PathVariable UUID meetingId,
			@RequestParam(required = false) UUID actorId) {
		return peerRecordingService.recording(CurrentActor.resolve(actorId), meetingId);
	}

	/** The signed-in peer mentor's own profile; 404 until the wizard publishes one. */
	@GetMapping("/profile")
	public PeerMentorProfileResponse profile(@RequestParam(required = false) UUID actorId) {
		return peerMentoringService.profile(CurrentActor.resolve(actorId));
	}

	@PutMapping("/profile")
	public PeerMentorProfileResponse saveProfile(@Valid @RequestBody SavePeerMentorProfileRequest request) {
		return peerMentoringService.saveProfile(CurrentActor.resolve(request.actorId()), request);
	}

	@PutMapping("/profile/intake")
	public PeerMentorProfileResponse saveIntake(@Valid @RequestBody SavePeerMentorIntakeRequest request) {
		return peerMentoringService.saveIntake(CurrentActor.resolve(request.actorId()), request.menteeCapacity(),
				request.acceptingRequests());
	}

	/** The peer mentor's unfinished wizard ("Taslak kaydet"); 404 when there is none. */
	@GetMapping("/profile/draft")
	public PeerMentorProfileDraftResponse draft(@RequestParam(required = false) UUID actorId) {
		return peerMentorDraftService.find(CurrentActor.resolve(actorId));
	}

	@PutMapping("/profile/draft")
	public PeerMentorProfileDraftResponse saveDraft(@Valid @RequestBody SavePeerMentorProfileDraftRequest request) {
		return peerMentorDraftService.save(CurrentActor.resolve(request.actorId()), request.draft());
	}

	@DeleteMapping("/profile/draft")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void deleteDraft(@RequestParam(required = false) UUID actorId) {
		peerMentorDraftService.delete(CurrentActor.resolve(actorId));
	}

	@PostMapping("/requests")
	@ResponseStatus(HttpStatus.CREATED)
	public PeerMentoringRequestResponse create(@Valid @RequestBody CreatePeerMentoringRequest request) {
		return peerMentoringService.create(CurrentActor.resolve(request.actorId()), request);
	}
}
