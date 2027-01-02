package com.dps.teknokent.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateMeetingRequest;
import com.dps.teknokent.dto.requests.InviteMeetingGuestRequest;
import com.dps.teknokent.dto.requests.LogMeetingRequest;
import com.dps.teknokent.dto.requests.SubmitMeetingFeedbackRequest;
import com.dps.teknokent.dto.requests.UpdateMeetingRequest;
import com.dps.teknokent.dto.responses.MeetingFeedbackResponse;
import com.dps.teknokent.dto.responses.MeetingResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.PeerMeetingReportRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class MeetingService {

	private static final int MAX_RATED_LOOKUP = 50;

	private final MeetingRepository meetingRepository;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final DomainLookupService domainLookupService;
	private final MeetingFeedbackRepository meetingFeedbackRepository;
	private final AppUserRepository appUserRepository;
	private final NotificationService notificationService;
	private final DocumentRequestService documentRequestService;
	private final TranscriptBotCapacityService transcriptBotCapacity;
	private final ApplicationEventPublisher eventPublisher;
	private final MentorMeetingTargets mentorMeetingTargets;
	private final StartupAccessService startupAccessService;
	private final MeetingAssistantShareService shareService;
	private final PeerMeetingReportRepository peerMeetingReportRepository;
	private final IskurDayLock iskurDayLock;
	private final MentorProfileService mentorProfileService;
	private final MentorSlotHolds mentorSlotHolds;

	public MeetingService(
			MeetingRepository meetingRepository,
			MentorshipRequestRepository mentorshipRequestRepository,
			DomainLookupService domainLookupService,
			MeetingFeedbackRepository meetingFeedbackRepository,
			AppUserRepository appUserRepository,
			NotificationService notificationService,
			DocumentRequestService documentRequestService,
			TranscriptBotCapacityService transcriptBotCapacity,
			ApplicationEventPublisher eventPublisher,
			MentorMeetingTargets mentorMeetingTargets,
			StartupAccessService startupAccessService,
			MeetingAssistantShareService shareService,
			PeerMeetingReportRepository peerMeetingReportRepository,
			IskurDayLock iskurDayLock,
			MentorProfileService mentorProfileService,
			MentorSlotHolds mentorSlotHolds) {
		this.meetingRepository = meetingRepository;
		this.mentorshipRequestRepository = mentorshipRequestRepository;
		this.domainLookupService = domainLookupService;
		this.meetingFeedbackRepository = meetingFeedbackRepository;
		this.appUserRepository = appUserRepository;
		this.notificationService = notificationService;
		this.documentRequestService = documentRequestService;
		this.transcriptBotCapacity = transcriptBotCapacity;
		this.eventPublisher = eventPublisher;
		this.mentorMeetingTargets = mentorMeetingTargets;
		this.startupAccessService = startupAccessService;
		this.shareService = shareService;
		this.peerMeetingReportRepository = peerMeetingReportRepository;
		this.iskurDayLock = iskurDayLock;
		this.mentorProfileService = mentorProfileService;
		this.mentorSlotHolds = mentorSlotHolds;
	}

	/**
	 * A mentor's own meetings, or a startup's for its team and staff (admins, its program's coordinators).
	 */
	@Transactional(readOnly = true)
	public List<MeetingResponse> findAll(UUID actorId, @Nullable UUID organizationId, @Nullable UUID mentorId) {
		UUID scope = organizationId;
		UUID mentor = mentorId;
		AppUser actor = domainLookupService.requireUser(actorId);
		if (mentor == null && scope == null) {
			// No scope named: the caller's own meetings on their default side, and none for a teamless member.
			if (MentoringSide.mentorByDefault(actor)) {
				mentor = actorId;
			} else if (actor.getOrganization() == null) {
				return List.of();
			} else {
				scope = actor.getOrganization().getId();
			}
		}
		requireMayList(actor, scope, mentor);
		// Without a mentor, the scope was named or defaulted above: never "every meeting".
		List<Meeting> meetings = mentor != null
				? meetingRepository.findByMentorIdOrderByScheduledAtDesc(mentor)
				: meetingRepository.findByOrganizationIdOrderByScheduledAtDesc(Objects.requireNonNull(scope));
		return meetings.stream()
				.map(MeetingResponse::fromEntity)
				.toList();
	}

	private void requireMayList(AppUser actor, @Nullable UUID organizationId, @Nullable UUID mentorId) {
		if (mentorId != null) {
			if (!mentorId.equals(actor.getId()) && !actor.has(UserRole.ADMIN)) {
				throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.ownRecordsOnly"));
			}
		} else if (organizationId != null && !startupAccessService.isTeamOrStaff(actor, organizationId)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.startupTeamOnly"));
		}
	}

	/**
	 * A mentor's meeting with a startup they may plan one with (see {@link MentorMeetingTargets}), or a meeting of
	 * the caller's own team without a mentor. A program meeting is copied onto the calendar of each other mentor of
	 * the program; a copy that finds no free recording bot is left out rather than failing the meeting.
	 */
	@Transactional
	public MeetingResponse create(UUID actorId, CreateMeetingRequest request) {
		if (request.mentorId() == null) {
			AppUser actor = domainLookupService.requireUser(actorId);
			UUID own = actor.getOrganization() == null ? null : actor.getOrganization().getId();
			if (own == null || (request.organizationId() != null && !own.equals(request.organizationId()))) {
				throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.startupTeamOnly"));
			}
			return MeetingResponse.fromEntity(createMeeting(request.withParties(own, null), true));
		}
		if (!request.mentorId().equals(actorId)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.ownRecordsOnly"));
		}
		MentorMeetingTargets.Target target = mentorMeetingTargets.resolve(actorId, request.mentorshipRequestId(),
				request.programId(), request.organizationId());
		Meeting created = createMeeting(request.withParties(target.organizationId(), actorId), true);
		for (UUID otherMentorId : target.otherMentorIds()) {
			try {
				createMeeting(request.withParties(target.organizationId(), otherMentorId), false);
			} catch (ConflictException noFreeBot) {
				log.warn("Program meeting {} not copied to mentor {}: {}", created.getId(), otherMentorId,
						noFreeBot.getMessage());
			}
		}
		return MeetingResponse.fromEntity(created);
	}

	/**
	 * A meeting whose startup and mentor the calling service has already settled and checked (an accepted meeting
	 * proposal); no request reaches it, so it checks nobody.
	 */
	@Transactional
	public MeetingResponse createSettled(CreateMeetingRequest request) {
		if (request.organizationId() == null) {
			throw new InvalidRequestException("organizationId is required");
		}
		return MeetingResponse.fromEntity(createMeeting(request, true));
	}

	// The team hears about a program meeting once, not once for every mentor's copy.
	private Meeting createMeeting(CreateMeetingRequest request, boolean notifyTeam) {
		AppUser mentor = null;
		if (request.mentorId() != null) {
			mentor = domainLookupService.requireUser(request.mentorId());
			if (!mentor.has(UserRole.MENTOR)) {
				throw new InvalidRequestException("Selected user does not have the MENTOR role");
			}
		}
		Organization organization = domainLookupService.requireOrganization(request.organizationId());
		Meeting meeting = Meeting.fromRequest(request, organization, mentor);
		if (mentor != null) {
			meeting.setMentorshipRequest(resolveAcceptedMentorship(organization, mentor, request.agenda()));
			requireLoggedDayOpen(meeting.getMentorshipRequest(), meeting.getScheduledAt());
		}
		copyBotDispatchIfSameLink(meeting);
		transcriptBotCapacity.requireSlot(meeting);
		Meeting saved = meetingRepository.save(meeting);
		if (notifyTeam) {
			notifyOrgMentees(saved);
		}
		if (mentor != null) {
			documentRequestService.saveTitlesOnMeeting(saved, mentor, request.requestedDocuments());
		}
		return saved;
	}

	private void notifyOrgMentees(Meeting meeting) {
		if (meeting.getOrganization() == null) {
			return;
		}
		appUserRepository.findByOrganizationIdOrderByFullNameAsc(meeting.getOrganization().getId()).stream()
				.filter(user -> user.has(UserRole.MENTEE))
				.forEach(mentee -> notificationService.create(
						mentee,
						NotificationCategory.MEETING_CHANGE,
						Texts.get(mentee, "notification.meetingPlanned.title"),
						Texts.get(mentee, "notification.meetingPlanned.body",
								meeting.getMentor() == null
										? Texts.get(mentee, "notification.yourMentor")
										: meeting.getMentor().getFullName(),
								meeting.getOrganization().getName(),
								meeting.getScheduledAt() == null
										? ""
										: " · " + MeetingSlotTimes.formatForPeople(meeting.getScheduledAt(),
												mentee.getPreferredLanguage())),
						"/mentorships?tab=active"));
	}

	private MentorshipRequest resolveAcceptedMentorship(
			Organization organization,
			AppUser mentor,
			String agenda) {
		Optional<MentorshipRequest> accepted = mentorshipRequestRepository
				.findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
						mentor.getId(), organization.getId(), MentorshipRequestStatus.ACCEPTED);
		if (accepted.isPresent() && !hasSession(accepted.get())) {
			return accepted.get();
		}

		for (MentorshipRequestStatus open : List.of(
				MentorshipRequestStatus.PENDING,
				MentorshipRequestStatus.MORE_INFO_REQUESTED,
				MentorshipRequestStatus.COUNTER_PROPOSED)) {
			Optional<MentorshipRequest> openRequest = mentorshipRequestRepository
					.findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
							mentor.getId(), organization.getId(), open);
			if (openRequest.isPresent() && !hasSession(openRequest.get())) {
				MentorshipRequest request = openRequest.get();
				if (PeerTopicCategory.fromText(request.getSupportArea()) != null) {
					mentorSlotHolds.lockPair(mentor.getId(), request.getRequester().getId());
					if (mentorProfileService.isFull(mentor.getId())) {
						throw new ConflictException(Texts.forRequest("error.peerAcceptFull"));
					}
				}
				// The request was read before its lock: answered or withdrawn meanwhile, it is not accepted here.
				mentorshipRequestRepository.findForUpdate(request.getId());
				if (mentorshipRequestRepository.findStatusById(request.getId()).filter(open::equals).isEmpty()) {
					throw new ConflictException(Texts.forRequest("error.requestJustChanged"));
				}
				request.recordDecision(MentorshipRequestStatus.ACCEPTED, "Takvimden oluşturuldu");
				return mentorshipRequestRepository.saveAndFlush(request);
			}
		}

		AppUser requester = domainLookupService.requireOrganizationMentee(organization.getId());
		MentorshipRequest created = MentorshipRequest.forCalendarMeeting(
				requester, organization, mentor, agenda);
		return mentorshipRequestRepository.saveAndFlush(created);
	}

	private boolean hasSession(MentorshipRequest request) {
		return meetingRepository.existsByMentorshipRequestIdAndStatusNot(request.getId(), MeetingStatus.CANCELLED);
	}

	/**
	 * Every copy of the meeting's session, for its mentor or an admin.
	 */
	@Transactional(readOnly = true)
	public List<MeetingResponse> findRoom(UUID meetingId, UUID actorId) {
		Meeting meeting = requireMeeting(meetingId);
		requireMentorOrAdmin(meeting, actorId);
		return roommates(meeting).stream()
				.map(MeetingResponse::fromEntity)
				.toList();
	}

	@Transactional
	public MeetingResponse inviteGuest(UUID meetingId, UUID actorId, InviteMeetingGuestRequest request) {
		if (request.organizationId() == null && request.mentorId() == null) {
			throw new InvalidRequestException("A startup or mentor is required.");
		}
		Meeting source = requireMeeting(meetingId);
		requireMentorOrAdmin(source, actorId);
		// A peer session is the two students' alone; a guest's copy would also carry its recording flag.
		if (isPeerSession(source.getMentorshipRequest())) {
			throw new ConflictException(Texts.forRequest("error.peerSessionNoGuests"));
		}
		if (isMeetingMentor(source, actorId)) {
			requireMayInvite(source, actorId, request);
		}
		Organization organization = request.organizationId() == null
				? source.getOrganization()
				: domainLookupService.requireOrganization(request.organizationId());
		AppUser mentor = request.mentorId() == null
				? source.getMentor()
				: requireMentor(request.mentorId());
		if (mentor != null) {
			Optional<Meeting> existing = meetingRepository.findByMentorIdAndOrganizationIdAndScheduledAt(
					mentor.getId(), organization.getId(), source.getScheduledAt());
			if (existing.isPresent()) {
				return MeetingResponse.fromEntity(existing.get());
			}
		}
		Meeting copy = source.copyFor(organization, mentor);
		copyBotDispatchIfSameLink(copy);
		return MeetingResponse.fromEntity(meetingRepository.save(copy));
	}

	// What the mentor may bring in: a mentor they share a program with, and a startup they may plan a meeting with.
	private void requireMayInvite(Meeting source, UUID mentorId, InviteMeetingGuestRequest request) {
		if (request.mentorId() != null) {
			mentorMeetingTargets.requireGuestMentor(mentorId, request.mentorId());
		}
		UUID organizationId = request.organizationId();
		boolean sameStartup = organizationId == null
				|| (source.getOrganization() != null && organizationId.equals(source.getOrganization().getId()));
		if (!sameStartup) {
			mentorMeetingTargets.resolve(mentorId, null, request.programId(), organizationId);
		}
	}

	@Transactional
	public void deleteRoom(UUID meetingId, UUID actorId) {
		meetingRepository.findForUpdate(meetingId);
		Meeting meeting = requireMeeting(meetingId);
		requireMentorOrAdmin(meeting, actorId);
		List<Meeting> room = roommates(meeting);
		// The mentor's own delete takes logged time away; an admin's clean-up is not held back by it.
		if (isMeetingMentor(meeting, actorId)) {
			room.stream()
					.filter(mate -> mate.getStatus() != MeetingStatus.CANCELLED && mate.getNoShowAt() == null)
					.forEach(mate -> requireLoggedDayOpen(mate.getMentorshipRequest(), mate.getScheduledAt()));
		}
		// Locked in id order, as a delete of a peer recording does: a transcript arriving meanwhile waits and then
		// finds no meeting to store it for.
		room.stream().map(Meeting::getId).sorted().forEach(meetingRepository::findForUpdate);
		for (Meeting mate : room) {
			// A deleted peer session keeps nothing, but its bot must not stay in the room with nothing watching it.
			PeerBotRecall.discardingIfInRoom(mate, eventPublisher);
			shareService.deleteStored(mate.getId());
		}
		meetingRepository.deleteAll(room);
	}

	/**
	 * The meetings of a request's mentor and startup, for the mentor, the startup's team and staff.
	 */
	@Transactional(readOnly = true)
	public List<MeetingResponse> findTimelineForRequest(UUID mentorshipRequestId, UUID actorId) {
		MentorshipRequest request = requireMentorshipRequest(mentorshipRequestId);
		if (!actorId.equals(request.getMentor().getId())
				&& !startupAccessService.isTeamOrStaff(domainLookupService.requireUser(actorId),
						request.getOrganization().getId())) {
			throw new ResourceNotFoundException("Mentorship request not found: " + mentorshipRequestId);
		}
		return meetingRepository
				.findByMentorIdAndOrganizationIdOrderByScheduledAtDesc(
						request.getMentor().getId(), request.getOrganization().getId())
				.stream()
				.map(MeetingResponse::fromEntity)
				.toList();
	}

	@Transactional
	public MeetingResponse logMeeting(UUID mentorshipRequestId, LogMeetingRequest logRequest) {
		MentorshipRequest request = requireMentorshipRequest(mentorshipRequestId);
		if (request.getStatus() != MentorshipRequestStatus.ACCEPTED) {
			throw new InvalidRequestException("Meetings can only be logged for accepted requests");
		}
		if (!request.getMentor().getId().equals(logRequest.mentorId())) {
			throw new InvalidRequestException("Only the assigned mentor can log a meeting for this request");
		}
		// Locked before it is read, as update() does: a bot sent or a recording deleted meanwhile must not be written
		// over. The request first, as ending a mentorship takes it before its meetings, and V156's trigger takes it on
		// a move.
		mentorshipRequestRepository.findForUpdate(request.getId());
		meetingRepository.findAllByMentorshipRequestIdForUpdate(request.getId());
		Meeting meeting = loggedSession(request);
		guardPeerSession(request, meeting != null && meeting.isTranscribeRequested(), logRequest.transcribeRequested(),
				logRequest.meetLink());
		// As in update(): a peer session is called off only through its cancel, which keeps the reason and tells the
		// other student; nor is one logged as cancelled from the start.
		if (isPeerSession(request) && logRequest.status() == MeetingStatus.CANCELLED) {
			throw new InvalidRequestException(Texts.forRequest("error.peerSessionCancelNeedsReason"));
		}
		if (meeting != null && moves(meeting, request, logRequest)) {
			RecordingConsentGate.refuseMoveWhileRecording(meeting);
		}
		requireLoggedDaysOpen(request, meeting, logRequest);
		BotSlot before = meeting == null ? null : BotSlot.of(meeting);
		if (meeting == null) {
			meeting = Meeting.forLoggedEntry(
					request,
					logRequest.scheduledAt(),
					logRequest.durationMinutes(),
					logRequest.agenda(),
					logRequest.notes(),
					logRequest.outcomes(),
					logRequest.status(),
					linkFor(request, logRequest.meetLink()),
					Boolean.TRUE.equals(logRequest.transcribeRequested()));
		} else {
			meeting.moveTo(
					logRequest.scheduledAt() != null ? logRequest.scheduledAt() : meeting.getScheduledAt(),
					logRequest.durationMinutes() != null ? logRequest.durationMinutes() : meeting.getDurationMinutes());
			if (logRequest.agenda() != null) {
				meeting.setAgenda(TextUtils.normalizeOptional(logRequest.agenda()));
			}
			if (logRequest.notes() != null) {
				meeting.setNotes(TextUtils.normalizeOptional(logRequest.notes()));
			}
			if (logRequest.outcomes() != null) {
				meeting.setOutcomes(TextUtils.normalizeOptional(logRequest.outcomes()));
			}
			if (logRequest.status() != null) {
				if (logRequest.status() != MeetingStatus.SCHEDULED) {
					PeerBotRecall.ifInRoom(meeting, eventPublisher);
				}
				meeting.setStatus(logRequest.status());
			}
			if (logRequest.meetLink() != null) {
				setLink(meeting, request, logRequest.meetLink());
			}
			if (logRequest.transcribeRequested() != null && !isPeerSession(request)) {
				meeting.setTranscribeRequested(Boolean.TRUE.equals(logRequest.transcribeRequested()));
			}
		}
		copyBotDispatchIfSameLink(meeting);
		// Only a new time or a newly asked-for bot is checked, so editing notes never trips on an older booking.
		if (!BotSlot.of(meeting).equals(before)) {
			transcriptBotCapacity.requireSlot(meeting);
		}
		Meeting saved = meetingRepository.saveAndFlush(meeting);
		documentRequestService.copyFromRequestToMeeting(request, saved);
		return MeetingResponse.fromEntity(saved);
	}

	/**
	 * The session a logged entry is about: the request's one ahead, else its latest that is not cancelled. A request
	 * with none gets a new one. A peer match books its later sessions through "Randevu al", not here.
	 */
	private @Nullable Meeting loggedSession(MentorshipRequest request) {
		List<Meeting> sessions = meetingRepository.findNotCancelledByMentorshipRequestId(request.getId());
		return Meeting.upcomingAmong(sessions, Instant.now())
				.orElse(sessions.isEmpty() ? null : sessions.getLast());
	}

	/** A logged entry that changes the mentor's time: both the day the session leaves and the one it comes to. */
	private void requireLoggedDaysOpen(MentorshipRequest request, @Nullable Meeting meeting,
			LogMeetingRequest logRequest) {
		Instant start = logRequest.scheduledAt();
		Integer minutes = logRequest.durationMinutes();
		if (meeting != null) {
			boolean newTime = start != null && !start.equals(meeting.getScheduledAt());
			boolean newLength = minutes != null && !minutes.equals(meeting.getDurationMinutes());
			if (!newTime && !newLength) {
				return;
			}
			requireLoggedDayOpen(request, meeting.getScheduledAt());
		}
		if (start != null) {
			requireLoggedDayOpen(request, start);
		}
	}

	/** A logged entry that gives the meeting another time, length or link. */
	private static boolean moves(Meeting meeting, MentorshipRequest request, LogMeetingRequest logRequest) {
		Instant start = logRequest.scheduledAt();
		Integer minutes = logRequest.durationMinutes();
		String link = logRequest.meetLink();
		boolean newTime = start != null && !start.equals(meeting.getScheduledAt());
		boolean newLength = minutes != null && !minutes.equals(meeting.getDurationMinutes());
		boolean newLink = link != null && !Objects.equals(linkFor(request, link), meeting.getMeetLink());
		return newTime || newLength || newLink;
	}

	/** For a recorded meeting about to move outside this service: refuses when its new time has no free bot. */
	public void requireTranscriptBotSlot(Meeting meeting, Instant start, Integer durationMinutes) {
		transcriptBotCapacity.requireSlot(meeting, start, durationMinutes);
	}

	private record BotSlot(Instant start, Integer durationMinutes, boolean recorded) {
		static BotSlot of(Meeting meeting) {
			return new BotSlot(meeting.getScheduledAt(), meeting.getDurationMinutes(), meeting.isTranscribeRequested());
		}
	}

	/**
	 * The meeting's mentor or an admin may change anything. A member of its team may write the notes and outcomes,
	 * mark the bot sent and close the meeting, which is what the team's assistant and summary pages send; the link,
	 * the recording choice and any other status stay the mentor's.
	 */
	@Transactional
	public MeetingResponse update(UUID meetingId, UUID actorId, UpdateMeetingRequest request) {
		// Locked before it is read, as PeerRecordingService does: a link change may clear a consent given meanwhile.
		// Its request first, as a reopened session makes V156's trigger lock the request after this row otherwise.
		meetingRepository.findMentorshipRequestIdById(meetingId).ifPresent(mentorshipRequestRepository::findForUpdate);
		meetingRepository.findForUpdate(meetingId);
		Meeting meeting = meetingRepository.findById(meetingId)
				.orElseThrow(() -> new ResourceNotFoundException("Meeting not found: " + meetingId));
		requireMayUpdate(meeting, actorId, request);
		guardPeerSession(meeting.getMentorshipRequest(), meeting.isTranscribeRequested(), request.transcribeRequested(),
				request.meetLink());
		// A cancelled peer session stays cancelled: the other student was told so, and a new time is a new booking.
		if (isPeerSession(meeting.getMentorshipRequest()) && meeting.getStatus() == MeetingStatus.CANCELLED
				&& request.status() != null && request.status() != MeetingStatus.CANCELLED) {
			throw new InvalidRequestException(Texts.forRequest("error.peerSessionCancelled"));
		}
		// A peer session is called off only through its cancel, which keeps the reason and tells the other student.
		if (isPeerSession(meeting.getMentorshipRequest()) && meeting.getStatus() != MeetingStatus.CANCELLED
				&& request.status() == MeetingStatus.CANCELLED) {
			throw new InvalidRequestException(Texts.forRequest("error.peerSessionCancelNeedsReason"));
		}
		// Checked before anything is written, so a status sent with the new link can't get it past the check.
		if (request.meetLink() != null
				&& !Objects.equals(linkFor(meeting.getMentorshipRequest(), request.meetLink()),
						meeting.getMeetLink())) {
			RecordingConsentGate.refuseMoveWhileRecording(meeting);
		}
		if (request.notes() != null) {
			meeting.setNotes(request.notes());
		}
		if (request.outcomes() != null) {
			meeting.setOutcomes(request.outcomes());
		}
		if (request.status() != null) {
			if (request.status() != MeetingStatus.SCHEDULED) {
				PeerBotRecall.ifInRoom(meeting, eventPublisher);
			}
			meeting.setStatus(request.status());
		}
		if (request.meetLink() != null) {
			setLink(meeting, meeting.getMentorshipRequest(), request.meetLink());
			copyBotDispatchIfSameLink(meeting);
		}
		// A peer session's recording follows its two consents only; guardPeerSession refused any change above.
		if (request.transcribeRequested() != null && !isPeerSession(meeting.getMentorshipRequest())) {
			boolean wasRecorded = meeting.isTranscribeRequested();
			meeting.setTranscribeRequested(Boolean.TRUE.equals(request.transcribeRequested()));
			if (!wasRecorded) {
				transcriptBotCapacity.requireSlot(meeting);
			}
		}
		if (Boolean.TRUE.equals(request.transcriptBotDispatched())
				|| request.status() == MeetingStatus.COMPLETED) {
			Instant dispatched = meeting.getBotDispatchedAt() == null
					? Instant.now()
					: meeting.getBotDispatchedAt();
			List<Meeting> room = roommates(meeting);
			for (Meeting mate : room) {
				if (mate.getBotDispatchedAt() == null) {
					mate.setBotDispatchedAt(dispatched);
				}
				if (request.status() != null) {
					mate.setStatus(request.status());
				}
			}
			meetingRepository.saveAll(room);
		}
		return MeetingResponse.fromEntity(meetingRepository.saveAndFlush(meeting));
	}

	@Transactional
	public List<UUID> markBotStopped(String nativeMeetingId) {
		if (nativeMeetingId == null || nativeMeetingId.isBlank()) {
			return List.of();
		}
		String id = nativeMeetingId.trim();
		Instant now = Instant.now();
		List<Meeting> stopped = meetingRepository
				.findByStatusAndMeetLinkContainingIgnoreCaseOrderByIdAsc(MeetingStatus.SCHEDULED, id)
				.stream()
				.filter(meeting -> id.equalsIgnoreCase(nativeMeetingIdOf(meeting)))
				// An ended slot that had a bot is closed too; left SCHEDULED, the watchdog stopped its bot every 30 s.
				.filter(meeting -> isRunningSlot(meeting, now)
						|| (meeting.getBotDispatchedAt() != null && hasEnded(meeting, now)))
				.toList();
		for (Meeting meeting : stopped) {
			meeting.setStatus(MeetingStatus.COMPLETED);
			if (meeting.getBotDispatchedAt() == null) {
				meeting.setBotDispatchedAt(now);
			}
		}
		meetingRepository.saveAll(stopped);
		return stopped.stream().map(Meeting::getId).toList();
	}

	private static @Nullable String nativeMeetingIdOf(Meeting meeting) {
		String meetLink = meeting.getMeetLink();
		if (meetLink == null || meetLink.isBlank()) {
			return null;
		}
		try {
			return MeetingUrlParser.parse(meetLink).nativeMeetingId();
		} catch (RuntimeException unsupportedLink) {
			return null;
		}
	}

	private static boolean hasEnded(Meeting meeting, Instant now) {
		Instant start = meeting.getScheduledAt();
		return start != null && now.isAfter(start.plus(durationOf(meeting)
				+ TranscriptBotConstants.DISPATCH_GRACE_MINUTES, ChronoUnit.MINUTES));
	}

	private static int durationOf(Meeting meeting) {
		return meeting.getDurationMinutes() == null
				? TranscriptBotConstants.DEFAULT_DURATION_MINUTES
				: meeting.getDurationMinutes();
	}

	private static boolean isRunningSlot(Meeting meeting, Instant now) {
		Instant start = meeting.getScheduledAt();
		if (start == null
				|| start.isAfter(now.plus(TranscriptBotConstants.BOT_JOIN_LEAD_MINUTES, ChronoUnit.MINUTES))) {
			return false;
		}
		return !hasEnded(meeting, now);
	}

	@Transactional
	public MeetingFeedbackResponse submitFeedback(
			UUID meetingId, UUID authorId, SubmitMeetingFeedbackRequest request) {
		Meeting meeting = domainLookupService.requireMeeting(meetingId);
		AppUser author = domainLookupService.requireUser(authorId);
		requireMeetingParticipant(meeting, author);

		// A peer mentor is a student too, so only who asked for the session tells its rating apart from theirs; the
		// reports and the no-show check count a peer session's student feedback as its mentee's.
		if (isPeerSession(meeting.getMentorshipRequest())
				&& !meeting.getMentorshipRequest().getRequester().getId().equals(authorId)) {
			throw new InvalidRequestException(Texts.forRequest("error.peerSessionRatedByMentee"));
		}
		if (meetingFeedbackRepository.findByMeetingIdAndAuthorId(meetingId, authorId).isPresent()) {
			throw new ConflictException("Feedback already submitted for this meeting.");
		}
		// Only a peer session that took place is rated: it counts in the mentor's average and the program's report.
		// Startup meetings keep their flow, which can complete a meeting early and go straight to its feedback.
		if (isPeerSession(meeting.getMentorshipRequest()) && (meeting.getStatus() == MeetingStatus.CANCELLED
				|| meeting.getNoShowAt() != null || meeting.getScheduledAt().isAfter(Instant.now()))) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingFeedbackNotHeld"));
		}

		MeetingFeedback feedback = new MeetingFeedback();
		feedback.setMeeting(meeting);
		feedback.setAuthor(author);
		feedback.setCreatedAt(Instant.now());
		feedback.getRatings().addAll(request.ratings());
		feedback.getBenefits().addAll(request.benefits());

		MeetingFeedbackResponse saved = MeetingFeedbackResponse
				.fromEntity(meetingFeedbackRepository.saveAndFlush(feedback));
		Set<UUID> affected = new HashSet<>(Set.of(authorId));
		if (meeting.getMentor() != null) {
			affected.add(meeting.getMentor().getId());
		}
		eventPublisher.publishEvent(new AchievementsMayChangeEvent(affected));
		return saved;
	}

	/**
	 * The mentor's "Görüşme yapıldı" on a meeting that has started, or its undo. It covers the whole room, so a
	 * group session counts once for the mentor and once for each team in it.
	 */
	@Transactional
	public MeetingResponse confirmHeld(UUID meetingId, UUID mentorId, boolean held) {
		Meeting meeting = requireMeeting(meetingId);
		if (meeting.getMentor() == null || !meeting.getMentor().getId().equals(mentorId)) {
			throw new InvalidRequestException("Only the meeting's mentor can confirm that it was held.");
		}
		if (held && meeting.getStatus() == MeetingStatus.CANCELLED) {
			throw new InvalidRequestException("A cancelled meeting cannot be confirmed as held.");
		}
		Instant now = Instant.now();
		if (held && meeting.getScheduledAt().isAfter(now)) {
			throw new InvalidRequestException("A meeting can be confirmed as held only after it starts.");
		}
		if (held && meeting.getNoShowAt() != null) {
			throw new ConflictException(Texts.forRequest("error.meetingMarkedNoShow"));
		}
		// A guest mentor's copy of the session is in the room too, and it is that mentor's to confirm.
		List<Meeting> room = roommates(meeting).stream()
				.filter(mate -> mate.getMentor() != null && mate.getMentor().getId().equals(mentorId))
				.filter(mate -> meeting.getScheduledAt().equals(mate.getScheduledAt()))
				.toList();
		// Sending a report marked its session as held, and the mark stays as long as the report does. The undo covers
		// the whole room, so a roommate's sent report refuses it too.
		if (!held && (hasSentPeerReport(meeting) || room.stream().anyMatch(this::hasSentPeerReport))) {
			throw new ConflictException(Texts.forRequest("error.meetingHeldReportSent"));
		}
		for (Meeting mate : room) {
			if (!held) {
				mate.setHeldConfirmedAt(null);
			} else if (mate.getHeldConfirmedAt() == null && mate.getStatus() != MeetingStatus.CANCELLED
			// A team the mentor marked as a no-show in a shared room stays one; held and no-show exclude
			// each other in the database.
					&& mate.getNoShowAt() == null) {
				mate.setHeldConfirmedAt(now);
			}
		}
		meetingRepository.saveAll(room);
		if (held) {
			// The mentees who already left feedback can reach "Aktif Mentee" once the session counts as held.
			Set<UUID> affected = new HashSet<>(Set.of(mentorId));
			meetingFeedbackRepository.findMenteeFeedbackByMeetingIdIn(room.stream().map(Meeting::getId).toList())
					.forEach(item -> affected.add(item.getAuthor().getId()));
			eventPublisher.publishEvent(new AchievementsMayChangeEvent(affected));
		}
		return MeetingResponse.fromEntity(meeting);
	}

	/**
	 * The mentor's "Gelmedi" on a meeting that has started, or its undo. Unlike {@link #confirmHeld} it marks only
	 * this meeting: a no-show is one mentee's, not the whole room's. A held meeting must be undone first, so a quick
	 * second click never turns one into the other. Only a peer session has it, and not once the mentee rated it: their
	 * rating says they came, and the mark would hide it from the mentor's average. Nor once its report is sent.
	 */
	@Transactional
	public MeetingResponse markNoShow(UUID meetingId, UUID mentorId, boolean noShow) {
		Meeting meeting = requireMeeting(meetingId);
		if (meeting.getMentor() == null || !meeting.getMentor().getId().equals(mentorId)) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingNoShowMentorOnly"));
		}
		if (!isPeerSession(meeting.getMentorshipRequest())) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingNoShowPeerOnly"));
		}
		// Either way the session's time joins or leaves the mentor's day.
		if (noShow != (meeting.getNoShowAt() != null)) {
			requireLoggedDayOpen(meeting.getMentorshipRequest(), meeting.getScheduledAt());
		}
		if (!noShow) {
			meeting.setNoShowAt(null);
			return MeetingResponse.fromEntity(meetingRepository.save(meeting));
		}
		if (meeting.getStatus() == MeetingStatus.CANCELLED) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingNoShowCancelled"));
		}
		Instant now = Instant.now();
		if (meeting.getScheduledAt().isAfter(now)) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingNoShowNotStarted"));
		}
		if (meeting.getHeldConfirmedAt() != null) {
			throw new ConflictException(Texts.forRequest("error.meetingConfirmedHeld"));
		}
		if (!meetingFeedbackRepository.findMenteeFeedbackByMeetingIdIn(List.of(meeting.getId()))
				.isEmpty()) {
			throw new ConflictException(Texts.forRequest("error.meetingNoShowRated"));
		}
		// A sent report already counted the session in the mentor's hours; it stays counted unless sent back.
		if (hasSentPeerReport(meeting)) {
			throw new ConflictException(Texts.forRequest("error.meetingNoShowReportSent"));
		}
		if (meeting.getNoShowAt() == null) {
			meeting.setNoShowAt(now);
		}
		return MeetingResponse.fromEntity(meetingRepository.save(meeting));
	}

	/** A peer session's time counts in its mentor's İŞKUR day at {@code at}, which may already be sent. */
	private void requireLoggedDayOpen(@Nullable MentorshipRequest request, Instant at) {
		if (request != null && isPeerSession(request)) {
			iskurDayLock.requireMentoringOpen(request.getMentor().getId(), at);
		}
	}

	/** Whether the session's time counts in a day its mentor already sent, so it cannot move away from it. */
	boolean isLoggedDayLocked(Meeting meeting) {
		MentorshipRequest request = meeting.getMentorshipRequest();
		return request != null && isPeerSession(request)
				&& iskurDayLock.mentoringLocked(request.getMentor().getId(), meeting.getScheduledAt());
	}

	/** A peer session whose report was sent and not sent back: in review or approved. */
	private boolean hasSentPeerReport(Meeting meeting) {
		return isPeerSession(meeting.getMentorshipRequest()) && peerMeetingReportRepository
				.findByMeetingIdAndMenteeId(meeting.getId(), meeting.getMentorshipRequest().getRequester().getId())
				.filter(report -> !report.getStatus().editable()).isPresent();
	}

	@Transactional(readOnly = true)
	public Optional<MeetingFeedbackResponse> findFeedback(UUID meetingId, UUID authorId) {
		return meetingFeedbackRepository.findByMeetingIdAndAuthorId(meetingId, authorId)
				.map(MeetingFeedbackResponse::fromEntity);
	}

	@Transactional(readOnly = true)
	public List<UUID> ratedMeetingIds(List<UUID> meetingIds, UUID authorId) {
		if (meetingIds.size() > MAX_RATED_LOOKUP) {
			throw new InvalidRequestException("Too many meetings in one lookup.");
		}
		if (meetingIds.isEmpty()) {
			return List.of();
		}
		return meetingFeedbackRepository.findByMeetingIdInAndAuthorId(meetingIds, authorId).stream()
				.map(feedback -> feedback.getMeeting().getId())
				.toList();
	}

	private void requireMeetingParticipant(Meeting meeting, AppUser author) {
		boolean isMentor = meeting.getMentor() != null
				&& meeting.getMentor().getId().equals(author.getId());
		boolean isOrganizationMember = author.getOrganization() != null
				&& meeting.getOrganization() != null
				&& author.getOrganization().getId().equals(meeting.getOrganization().getId());
		if (!isMentor && !isOrganizationMember) {
			throw new InvalidRequestException("Only a meeting participant can leave feedback.");
		}
	}

	private MentorshipRequest requireMentorshipRequest(UUID mentorshipRequestId) {
		return mentorshipRequestRepository.findById(mentorshipRequestId)
				.orElseThrow(() -> new ResourceNotFoundException(
						"Mentorship request not found: " + mentorshipRequestId));
	}

	private Meeting requireMeeting(UUID meetingId) {
		return meetingRepository.findById(meetingId)
				.orElseThrow(() -> new ResourceNotFoundException("Meeting not found: " + meetingId));
	}

	private AppUser requireMentor(UUID mentorId) {
		AppUser mentor = domainLookupService.requireUser(mentorId);
		if (!mentor.has(UserRole.MENTOR)) {
			throw new InvalidRequestException("Selected user does not have the MENTOR role");
		}
		return mentor;
	}

	private List<Meeting> roommates(Meeting meeting) {
		return MeetingRooms.of(meeting, meetingRepository);
	}

	/**
	 * Only another copy of the same session shares its bot: a mentor's personal room holds next week's meeting too,
	 * and taking last week's dispatch would keep the dispatcher from ever sending that meeting a bot.
	 */
	private void copyBotDispatchIfSameLink(Meeting meeting) {
		String meetLink = meeting.getMeetLink();
		if (meetLink == null || meetLink.isBlank() || meeting.getBotDispatchedAt() != null
				|| meeting.getScheduledAt() == null) {
			return;
		}
		meetingRepository.findByMeetLinkAndScheduledAt(meetLink, meeting.getScheduledAt()).stream()
				.map(Meeting::getBotDispatchedAt)
				.filter(Objects::nonNull)
				.findFirst()
				.ifPresent(meeting::setBotDispatchedAt);
	}

	/**
	 * A peer session is recorded only when both people agree (PeerRecordingService), so nobody switches its bot here;
	 * its link must be a Google Meet one, the only kind the bot can join.
	 */
	private static void guardPeerSession(@Nullable MentorshipRequest request, boolean recorded,
			@Nullable Boolean transcribeRequested, @Nullable String meetLink) {
		if (!isPeerSession(request)) {
			return;
		}
		if (transcribeRequested != null && transcribeRequested != recorded) {
			throw new ConflictException(Texts.forRequest("error.peerRecordingByConsent"));
		}
		if (meetLink != null && !meetLink.isBlank() && meetCode(meetLink).isEmpty()) {
			throw new InvalidRequestException(Texts.forRequest("error.peerMeetLinkGoogleOnly"));
		}
	}

	/** The link as stored: a peer session's as the canonical Meet address, so it opens as a link and the bot joins. */
	private static @Nullable String linkFor(@Nullable MentorshipRequest request, @Nullable String meetLink) {
		String link = TextUtils.normalizeOptional(meetLink);
		if (link == null || !isPeerSession(request)) {
			return link;
		}
		return meetCode(link).map(MeetingUrlParser::canonicalUrl).orElse(link);
	}

	/**
	 * A new link for a meeting. Both people agreed to record a peer session in the room the old link opens, so another
	 * room needs their consent again, until it starts; from then on what was recorded stays as it is, and the
	 * retention job deletes it whatever the consents say.
	 */
	private static void setLink(Meeting meeting, @Nullable MentorshipRequest request, String meetLink) {
		String before = meeting.getMeetLink();
		String after = linkFor(request, meetLink);
		meeting.setMeetLink(after);
		if (isPeerSession(request) && before != null && !before.isBlank() && !before.equals(after)
				&& meeting.getBotDispatchedAt() == null && meeting.getScheduledAt().isAfter(Instant.now())) {
			meeting.setRecordConsentMentorAt(null);
			meeting.setRecordConsentMenteeAt(null);
			meeting.setTranscribeRequested(false);
		}
	}

	/** The Meet code in a link or a bare code, also a link typed without "https://". */
	private static Optional<MeetingUrlParser.Parsed> meetCode(String link) {
		String trimmed = link.trim();
		Optional<MeetingUrlParser.Parsed> parsed = MeetingUrlParser.tryParse(trimmed);
		return parsed.isPresent() || trimmed.contains("://")
				? parsed
				: MeetingUrlParser.tryParse("https://" + trimmed);
	}

	private static boolean isPeerSession(@Nullable MentorshipRequest request) {
		return request != null && PeerTopicCategory.fromText(request.getSupportArea()) != null;
	}

	private void requireMayUpdate(Meeting meeting, UUID actorId, UpdateMeetingRequest request) {
		AppUser actor = domainLookupService.requireUser(actorId);
		if (actor.has(UserRole.ADMIN) || isMeetingMentor(meeting, actorId)) {
			return;
		}
		if (!isTeamMember(meeting, actor)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.meetingNotParticipant"));
		}
		boolean mentorOnlyChange = request.meetLink() != null
				|| request.transcribeRequested() != null
				|| (request.status() != null && request.status() != MeetingStatus.COMPLETED);
		if (mentorOnlyChange) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN,
					Texts.forRequest("error.meetingTeamChangeNotAllowed"));
		}
	}

	private void requireMentorOrAdmin(Meeting meeting, UUID actorId) {
		if (isMeetingMentor(meeting, actorId)) {
			return;
		}
		if (!domainLookupService.requireUser(actorId).has(UserRole.ADMIN)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.meetingMentorOnly"));
		}
	}

	private static boolean isMeetingMentor(Meeting meeting, UUID userId) {
		return meeting.getMentor() != null && meeting.getMentor().getId().equals(userId);
	}

	private static boolean isTeamMember(Meeting meeting, AppUser user) {
		return user.getOrganization() != null
				&& meeting.getOrganization() != null
				&& user.getOrganization().getId().equals(meeting.getOrganization().getId());
	}
}
