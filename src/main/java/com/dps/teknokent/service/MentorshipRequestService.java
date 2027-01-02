package com.dps.teknokent.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingProposalStatus;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestMessageType;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipWorkspaceTab;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.AcceptProposedSlotRequest;
import com.dps.teknokent.dto.requests.CreateMentorshipRequestSubmission;
import com.dps.teknokent.dto.requests.DecideMentorshipRequest;
import com.dps.teknokent.dto.requests.PostMentorMessageRequest;
import com.dps.teknokent.dto.requests.RecommendationEvidenceSubmission;
import com.dps.teknokent.dto.requests.RecommendationSnapshotSubmission;
import com.dps.teknokent.dto.requests.ReplyToMentorshipRequest;
import com.dps.teknokent.dto.requests.ScheduleMentorshipRequest;
import com.dps.teknokent.dto.requests.UpdatePlannedSessionsRequest;
import com.dps.teknokent.dto.requests.WithdrawMentorshipRequest;
import com.dps.teknokent.dto.responses.MeetingResponse;
import com.dps.teknokent.dto.responses.MentorAvailabilitySlotResponse;
import com.dps.teknokent.dto.responses.MentorEvidenceResponse;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.dto.responses.MentorshipRequestMessageResponse;
import com.dps.teknokent.dto.responses.MentorshipRequestResponse;
import com.dps.teknokent.dto.responses.PageResponse;
import com.dps.teknokent.dto.responses.RecommendationSnapshotResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.MentorshipRequestMessage;
import com.dps.teknokent.entity.MentorshipRequestRecommendationItem;
import com.dps.teknokent.entity.MentorshipRequestRecommendationRun;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.RecommendationEvidenceSnapshot;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MeetingProposalRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorshipRequestMessageRepository;
import com.dps.teknokent.repository.MentorshipRequestRecommendationRunRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.MentorshipRequestWorkspaceQuery;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.service.PeerBusyTimes.Busy;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.ProposedSlots;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MentorshipRequestService {

	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MentorshipRequestWorkspaceQuery mentorshipRequestWorkspaceQuery;
	private final MentorshipRequestRecommendationRunRepository recommendationRunRepository;
	private final MentorshipRequestMessageRepository mentorshipRequestMessageRepository;
	private final MentorAvailabilitySlotRepository mentorAvailabilitySlotRepository;
	private final MeetingRepository meetingRepository;
	private final DomainLookupService domainLookupService;
	private final MentorProfileService mentorProfileService;
	private final MenteeProgramService menteeProgramService;
	private final ProgramRepository programRepository;
	private final NotificationService notificationService;
	private final MailService mailService;
	private final MessageMailService messageMailService;
	private final DocumentRequestService documentRequestService;
	private final StartupAccessService startupAccessService;
	private final MentorSlotHolds mentorSlotHolds;
	private final MeetingProposalRepository meetingProposalRepository;
	private final PeerBusyTimes peerBusyTimes;
	private final MentorEmailAccess mentorEmailAccess;
	private final IskurDayLock iskurDayLock;

	/**
	 * The caller names one of their own scopes; none named is their own team's, never "everyone".
	 */
	@Transactional(readOnly = true)
	public List<MentorshipRequestResponse> findAll(UUID actorId, @Nullable UUID requesterId,
			@Nullable UUID mentorId, @Nullable UUID requestedOrganizationId) {
		UUID organizationId = requestedOrganizationId;
		AppUser actor = domainLookupService.requireUser(actorId);
		if (requesterId == null && mentorId == null && organizationId == null) {
			// No scope named: the caller's own team's, and none for a caller without a team.
			if (actor.getOrganization() == null) {
				return List.of();
			}
			organizationId = actor.getOrganization().getId();
		}
		requireMayList(actor, requesterId, mentorId, organizationId);
		List<MentorshipRequest> requests;
		if (mentorId != null) {
			requests = mentorshipRequestRepository.findByMentorIdOrderByCreatedAtDesc(mentorId);
		} else if (organizationId != null) {
			requests = mentorshipRequestRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId);
		} else {
			requests = mentorshipRequestRepository.findByRequesterIdOrderByCreatedAtDesc(
					Objects.requireNonNull(requesterId));
		}
		return toResponses(requests);
	}

	/**
	 * A list scope names the caller's own requests: theirs as the mentor or as the requester, or a startup's for its
	 * team and staff (admins, its program's coordinators). The first scope named is the one listed.
	 */
	private void requireMayList(AppUser actor, @Nullable UUID requesterId, @Nullable UUID mentorId,
			@Nullable UUID organizationId) {
		boolean allowed;
		if (mentorId != null) {
			allowed = mentorId.equals(actor.getId()) || actor.has(UserRole.ADMIN);
		} else if (organizationId != null) {
			allowed = startupAccessService.isTeamOrStaff(actor, organizationId);
		} else {
			allowed = requesterId == null || requesterId.equals(actor.getId()) || actor.has(UserRole.ADMIN);
		}
		if (!allowed) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.ownRecordsOnly"));
		}
	}

	/** One tab of the caller's requests, under the scope rules of {@link #findAll}. */
	@Transactional(readOnly = true)
	public PageResponse<MentorshipRequestResponse> findWorkspacePage(
			UUID actorId,
			UUID mentorId,
			UUID requestedOrganizationId,
			MentorshipWorkspaceTab tab,
			Pageable pageable) {
		UUID organizationId = requestedOrganizationId;
		AppUser actor = domainLookupService.requireUser(actorId);
		if (mentorId == null && organizationId == null) {
			if (actor.getOrganization() == null) {
				return PageResponse.of(List.of(), Math.max(pageable.getPageNumber(), 0), pageable.getPageSize(), 0);
			}
			organizationId = actor.getOrganization().getId();
		}
		requireMayList(actor, null, mentorId, organizationId);
		Pageable safePageable = PageRequest.of(
				Math.max(pageable.getPageNumber(), 0),
				Math.max(pageable.getPageSize(), 1),
				pageable.getSort().isSorted() ? pageable.getSort() : Sort.by(Sort.Direction.DESC, "createdAt"));
		Page<MentorshipRequest> page = mentorshipRequestWorkspaceQuery.findPage(
				mentorId,
				organizationId,
				tab,
				safePageable,
				Instant.now());
		return PageResponse.of(
				toResponses(page.getContent()), page.getNumber(), page.getSize(), page.getTotalElements());
	}

	/**
	 * One request, for its mentor, its startup's team and staff; anyone else is told it does not exist.
	 */
	@Transactional(readOnly = true)
	public MentorshipRequestResponse findById(UUID id, UUID actorId) {
		return toResponse(requireReadable(id, actorId));
	}

	/**
	 * A request the requester sends for their own startup; without a startup named it is the requester's.
	 *
	 * @param requesterId the caller
	 */
	@Transactional
	public MentorshipRequestResponse submit(UUID requesterId, CreateMentorshipRequestSubmission request) {
		AppUser requester = domainLookupService.requireUser(requesterId);
		UUID own = requester.getOrganization() == null ? null : requester.getOrganization().getId();
		if (own == null || (request.organizationId() != null && !own.equals(request.organizationId()))) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN,
					Texts.forRequest("error.mentorshipRequestOwnStartup"));
		}
		// A peer topic code marks a peer request, whose one picked time holds the mentor's slot; only the peer flow
		// checks that time, so a caller's own request may not claim one.
		if (PeerTopicCategory.fromCode(TextUtils.trim(request.supportArea())) != null) {
			throw new InvalidRequestException(Texts.forRequest("error.peerRequestViaPeerFlow"));
		}
		return create(request.from(requesterId, own));
	}

	@Transactional
	public MentorshipRequestResponse create(CreateMentorshipRequestSubmission request) {
		if (request.requesterId().equals(request.mentorId())) {
			throw new InvalidRequestException(Texts.forRequest("error.selfMentorshipRequest"));
		}
		AppUser requester = domainLookupService.requireUser(request.requesterId());
		if (!requester.has(UserRole.MENTEE)) {
			throw new InvalidRequestException("Requester must have the MENTEE role");
		}

		AppUser mentor = domainLookupService.requireUser(request.mentorId());
		if (!mentor.has(UserRole.MENTOR)) {
			throw new InvalidRequestException("Selected user does not have the MENTOR role");
		}
		if (!MeetingSlotTimes.allBookable(ProposedSlots.preferred(request.requesterMessage()))) {
			throw new InvalidRequestException(Texts.forRequest("error.slotTooSoon"));
		}

		Organization organization = domainLookupService.requireOrganization(request.organizationId());
		if (organization.getApprovalStatus() != UserAccountStatus.APPROVED) {
			throw new InvalidRequestException(Texts.forRequest("error.startupNotApproved"));
		}
		Optional<UUID> programId = menteeProgramService.programOf(organization);
		if (programId.isPresent()
				&& !menteeProgramService.acceptedMentorIds(programId.get()).contains(mentor.getId())) {
			throw new InvalidRequestException(Texts.forRequest("error.mentorOutsideProgram"));
		}
		MentorshipRequest mentorshipRequest = MentorshipRequest.fromRequest(request, requester, organization, mentor);
		programId.flatMap(programRepository::findById).ifPresent(mentorshipRequest::setProgram);
		MentorshipRequest savedRequest = mentorshipRequestRepository.saveAndFlush(mentorshipRequest);
		if (request.recommendationSnapshot() != null) {
			saveRecommendationSnapshot(savedRequest, request.recommendationSnapshot());
		}
		String title = Texts.get(mentor, "notification.newRequest.title");
		String body = Texts.get(mentor, "notification.newRequest.body", requester.getFullName(),
				topicLabel(mentor, savedRequest.getSupportArea()));
		notificationService.create(mentor, title, body, "/mentor-dashboard");
		mailService.sendOptionalAfterCommit(
				mentor,
				NotificationCategory.GENERAL,
				title,
				Texts.get(mentor, "mail.newRequest.body", mentor.getFullName(), body,
						mailService.link("/mentor-dashboard")));
		return toResponse(savedRequest);
	}

	@Transactional
	public MentorshipRequestResponse decide(UUID id, DecideMentorshipRequest decision) {
		// Checked before the lock, so nobody else can hold the mentor's row.
		MentorshipRequestRepository.Parties parties = requireParties(id);
		AppUser mentor = domainLookupService.requireUser(decision.mentorId());
		if (!parties.getMentorId().equals(mentor.getId()) || !mentor.has(UserRole.MENTOR)) {
			throw new InvalidRequestException("Only the assigned mentor can decide this request");
		}
		if (decision.status() == MentorshipRequestStatus.ACCEPTED) {
			lockFor(parties.getMentorId(), parties.getRequesterId(), parties.getSupportArea());
		}
		MentorshipRequest request = requireForUpdate(id);
		if (request.getStatus() != MentorshipRequestStatus.PENDING
				&& request.getStatus() != MentorshipRequestStatus.MORE_INFO_REQUESTED) {
			throw new InvalidRequestException("Only pending requests can be decided");
		}
		if (decision.status() != MentorshipRequestStatus.ACCEPTED
				&& decision.status() != MentorshipRequestStatus.DECLINED
				&& decision.status() != MentorshipRequestStatus.MORE_INFO_REQUESTED
				&& decision.status() != MentorshipRequestStatus.COUNTER_PROPOSED) {
			throw new InvalidRequestException(
					"Decision status must be ACCEPTED, DECLINED, MORE_INFO_REQUESTED, or COUNTER_PROPOSED");
		}
		if (decision.status() == MentorshipRequestStatus.COUNTER_PROPOSED
				&& ProposedSlots.parse(decision.message()).isEmpty()) {
			throw new InvalidRequestException("At least one proposed slot is required");
		}
		if (decision.status() == MentorshipRequestStatus.COUNTER_PROPOSED
				&& !MeetingSlotTimes.allBookable(ProposedSlots.parse(decision.message()))) {
			throw new InvalidRequestException(Texts.forRequest("error.slotTooSoon"));
		}

		if (decision.status() == MentorshipRequestStatus.ACCEPTED) {
			requirePlace(request, "error.peerAcceptFull");
		}
		String message = TextUtils.trim(decision.message());
		request.recordDecision(decision.status(), message);
		if (decision.status() == MentorshipRequestStatus.MORE_INFO_REQUESTED) {
			saveMessage(request, mentor, MentorshipRequestMessageType.MENTOR_QUESTION, message);
		} else if (decision.status() == MentorshipRequestStatus.COUNTER_PROPOSED) {
			saveMessage(request, mentor, MentorshipRequestMessageType.MENTOR_MESSAGE, message);
		}
		MentorshipRequest savedRequest = mentorshipRequestRepository.saveAndFlush(request);
		if (decision.status() != MentorshipRequestStatus.DECLINED) {
			documentRequestService.saveTitlesOnRequest(savedRequest, mentor, decision.requestedDocuments());
		}
		if (decision.status() == MentorshipRequestStatus.ACCEPTED) {
			Instant chosen = MeetingSlotTimes.parseFromDecisionMessage(message);
			@Nullable
			Instant startsAt = chosen != null ? chosen : firstOpenPreferredSlot(savedRequest);
			// The student may have been booked with another peer mentor at this time since sending, or the mentor at
			// the student's picked time once its hold ran out; the throw rolls the acceptance back, so the request
			// stays open for the mentor to decline or try later, rather than accepted with no session.
			if (startsAt != null ? peerClash(savedRequest, startsAt) : peerPickedTimeAhead(savedRequest)) {
				throw new ConflictException(Texts.forRequest("error.peerAcceptClash"));
			}
			ensureMeetingForAccepted(savedRequest, startsAt);
		}
		notificationService.create(
				request.getRequester(),
				decision.status() == MentorshipRequestStatus.ACCEPTED
						? Texts.get(request.getRequester(), "notification.requestAccepted.title")
						: decision.status() == MentorshipRequestStatus.DECLINED
								? Texts.get(request.getRequester(), "notification.requestDeclined.title")
								: decision.status() == MentorshipRequestStatus.COUNTER_PROPOSED
										? Texts.get(request.getRequester(), "notification.requestCounterProposed.title")
										: Texts.get(request.getRequester(), "notification.requestInfoNeeded.title"),
				message,
				"/mentor-request/status?request=" + request.getId());
		return toResponse(savedRequest);
	}

	@Transactional
	public MentorshipRequestResponse acceptProposedSlot(UUID id, AcceptProposedSlotRequest acceptance) {
		MentorshipRequestRepository.Parties parties = requireParties(id);
		if (!parties.getRequesterId().equals(acceptance.requesterId())) {
			throw new InvalidRequestException("Only the requester can accept a proposed slot");
		}
		lockFor(parties.getMentorId(), parties.getRequesterId(), parties.getSupportArea());
		MentorshipRequest request = requireForUpdate(id);
		if (request.getStatus() != MentorshipRequestStatus.COUNTER_PROPOSED) {
			throw new InvalidRequestException("Only counter-proposed requests can accept a slot");
		}
		String selectedSlot = TextUtils.trim(acceptance.selectedSlot());
		if (!ProposedSlots.contains(request.getMentorMessage(), selectedSlot)) {
			throw new InvalidRequestException("Selected slot is not among the mentor proposals");
		}
		requirePlace(request, "error.peerMentorFull");
		Instant startsAt = MeetingSlotTimes.parseMachineSlot(selectedSlot);
		request.recordDecision(MentorshipRequestStatus.ACCEPTED, "Görüşme saati: " + selectedSlot);
		MentorshipRequest savedRequest = mentorshipRequestRepository.saveAndFlush(request);
		// Checked once this request is no longer open, so only someone else's meeting or held time counts; the throw
		// rolls the acceptance back.
		if (startsAt != null && mentorSlotHolds.isTaken(request.getMentor().getId(), startsAt)) {
			throw new ConflictException(Texts.forRequest("error.proposedSlotTaken"));
		}
		if (startsAt != null && peerClash(savedRequest, startsAt)) {
			throw new ConflictException(Texts.forRequest("error.peerSlotClash"));
		}
		ensureMeetingForAccepted(savedRequest, startsAt);
		notificationService.create(
				request.getMentor(),
				NotificationCategory.MEETING_CHANGE,
				Texts.get(request.getMentor(), "notification.slotChosen.title"),
				Texts.get(request.getMentor(), "notification.slotChosen.body", request.getRequester().getFullName()),
				"/mentorships");
		return toResponse(savedRequest);
	}

	@Transactional
	public MentorshipRequestResponse reply(UUID id, ReplyToMentorshipRequest reply) {
		MentorshipRequest request = requireForUpdate(id);
		if (!request.getRequester().getId().equals(reply.requesterId())) {
			throw new InvalidRequestException("Only the requester can reply to this request");
		}
		if (!allowsMessaging(request.getStatus())) {
			throw new InvalidRequestException("A message can only be sent on an open mentorship request");
		}
		boolean isReplyingToInfoRequest = request.getStatus() == MentorshipRequestStatus.MORE_INFO_REQUESTED;
		// On Hocam desktop /read is not called on mentorship requests, so mentorReadAt advances when the mentor
		// replies; this limits request e-mails to at most one per 24h until the mentor replies.
		Instant cutoff = MessageMailService.unreadCutoff(request.getMentorReadAt(), Instant.now());
		boolean alreadyMailedBatch = mentorshipRequestMessageRepository
				.existsByRequestIdAndAuthorIdAndCreatedAtAfter(request.getId(), request.getRequester().getId(), cutoff);
		saveMessage(request, request.getRequester(),
				isReplyingToInfoRequest ? MentorshipRequestMessageType.MENTEE_REPLY
						: MentorshipRequestMessageType.MENTEE_MESSAGE,
				TextUtils.trim(reply.message()));
		if (isReplyingToInfoRequest) {
			request.markReplied();
		}
		notificationService.create(
				request.getMentor(),
				NotificationCategory.MESSAGE,
				Texts.get(request.getMentor(),
						isReplyingToInfoRequest ? "notification.infoReplied.title"
								: "notification.startupMessage.title"),
				Texts.get(request.getMentor(), "notification.sentMessage.body", request.getRequester().getFullName()),
				"/mentor-dashboard");
		if (!alreadyMailedBatch) {
			messageMailService.sendNewMessage(request.getMentor(), request.getRequester().getFullName(),
					mentorMessageHref(request));
		}
		return toResponse(mentorshipRequestRepository.saveAndFlush(request));
	}

	@Transactional
	public MentorshipRequestResponse postMentorMessage(UUID id, PostMentorMessageRequest postMessage) {
		MentorshipRequest request = requireRequest(id);
		if (!request.getMentor().getId().equals(postMessage.mentorId())) {
			throw new InvalidRequestException("Only the assigned mentor can message this request");
		}
		if (!allowsMessaging(request.getStatus())) {
			throw new InvalidRequestException("Messages can only be sent on an open mentorship request");
		}
		// Proposed times belong to decide(). Refusing them here also keeps the e-mail limit below honest: a message
		// carrying a proposedSlots line would otherwise never count as mailed.
		if (!ProposedSlots.parse(postMessage.message()).isEmpty()) {
			throw new InvalidRequestException(Texts.forRequest("error.proposedSlotsOnlyInDecision"));
		}
		// Counter-proposals saved by decide() use MENTOR_MESSAGE with proposedSlots:... and send no message e-mail, so
		// ignore them here so a follow-up mentor message is still mailed. On Hocam desktop menteeReadAt advances when
		// the mentee replies, limiting e-mails to at most one per 24h until then.
		Instant cutoff = MessageMailService.unreadCutoff(request.getMenteeReadAt(), Instant.now());
		boolean alreadyMailedBatch = mentorshipRequestMessageRepository
				.findByRequestIdAndAuthorIdAndMessageTypeAndCreatedAtAfter(request.getId(),
						request.getMentor().getId(), MentorshipRequestMessageType.MENTOR_MESSAGE, cutoff)
				.stream()
				.anyMatch(existing -> ProposedSlots.parse(existing.getBody()).isEmpty());
		saveMessage(request, request.getMentor(), MentorshipRequestMessageType.MENTOR_MESSAGE,
				TextUtils.trim(postMessage.message()));
		notificationService.create(
				request.getRequester(),
				NotificationCategory.MESSAGE,
				Texts.get(request.getRequester(), "notification.mentorMessage.title"),
				Texts.get(request.getRequester(), "notification.sentMessage.body", request.getMentor().getFullName()),
				"/mentor-request/status?request=" + request.getId());
		if (!alreadyMailedBatch) {
			messageMailService.sendNewMessage(request.getRequester(), request.getMentor().getFullName(),
					menteeMessageHref(request));
		}
		return toResponse(request);
	}

	private static String mentorMessageHref(MentorshipRequest request) {
		return PeerTopicCategory.fromCode(request.getSupportArea()) != null
				? "/student/peer-mentoring?as=MENTOR"
				: "/mentor-dashboard";
	}

	private static String menteeMessageHref(MentorshipRequest request) {
		return PeerTopicCategory.fromCode(request.getSupportArea()) != null
				? "/student/peer-mentoring?tab=mine"
				: "/mentor-request/status?request=" + request.getId();
	}

	@Transactional
	public MentorshipRequestResponse updatePlannedSessions(UUID id, UpdatePlannedSessionsRequest update) {
		MentorshipRequest request = requireRequest(id);
		if (!request.getMentor().getId().equals(update.mentorId())) {
			throw new InvalidRequestException("Only the assigned mentor can plan the sessions of this request");
		}
		if (request.getStatus() != MentorshipRequestStatus.ACCEPTED) {
			throw new InvalidRequestException("Sessions can only be planned after the request is accepted");
		}
		request.planSessions(update.plannedSessionCount());
		return toResponse(mentorshipRequestRepository.saveAndFlush(request));
	}

	@Transactional
	public MentorshipRequestResponse markRead(UUID id, UUID actorId) {
		MentorshipRequest request = requireRequest(id);
		AppUser reader = domainLookupService.requireUser(actorId);
		if (!takesPartIn(request, reader)) {
			throw new InvalidRequestException("You are not part of this conversation");
		}
		request.markReadBy(reader, Instant.now());
		return toResponse(mentorshipRequestRepository.saveAndFlush(request));
	}

	@Transactional
	public MentorshipRequestResponse withdraw(UUID id, WithdrawMentorshipRequest withdrawal) {
		MentorshipRequest request = requireForUpdate(id);
		if (!request.getRequester().getId().equals(withdrawal.requesterId())) {
			throw new InvalidRequestException("Only the requester can withdraw this request");
		}
		if (request.getStatus() != MentorshipRequestStatus.PENDING
				&& request.getStatus() != MentorshipRequestStatus.MORE_INFO_REQUESTED
				&& request.getStatus() != MentorshipRequestStatus.COUNTER_PROPOSED) {
			throw new InvalidRequestException("Only an unanswered request can be withdrawn");
		}
		request.withdraw();
		return toResponse(mentorshipRequestRepository.saveAndFlush(request));
	}

	/**
	 * Under the same rule as {@link #findById(UUID, UUID)}.
	 */
	@Transactional(readOnly = true)
	public List<MentorAvailabilitySlotResponse> findAvailability(UUID id, UUID actorId) {
		MentorshipRequest request = requireReadable(id, actorId);
		if (request.getStatus() != MentorshipRequestStatus.ACCEPTED) {
			throw new InvalidRequestException(Texts.forRequest("error.sessionNeedsAcceptedRequest"));
		}
		// A peer match's times also clear the student's other sessions, as "Randevu al" will refuse those.
		List<Busy> busy = isPeer(request)
				? peerBusyTimes.of(request.getMentor(), request.getRequester(), request.getId())
				: List.of();
		return mentorSlotHolds.freeSlots(request.getMentor().getId()).stream()
				.filter(slot -> busy.stream().noneMatch(taken -> taken.overlaps(slot)))
				.map(slot -> new MentorAvailabilitySlotResponse(slot.getId(), slot.getStartsAt(),
						slot.getDurationMinutes(), false))
				.toList();
	}

	@Transactional
	public MeetingResponse scheduleMeeting(UUID id, ScheduleMentorshipRequest booking) {
		MentorshipRequest request = requireRequest(id);
		if (!request.getRequester().getId().equals(booking.requesterId())) {
			throw new InvalidRequestException(Texts.forRequest("error.sessionBookOnlyRequester"));
		}
		if (request.getStatus() != MentorshipRequestStatus.ACCEPTED) {
			throw new InvalidRequestException(Texts.forRequest("error.sessionNeedsAcceptedRequest"));
		}

		boolean peer = isPeer(request);
		lockFor(request.getMentor().getId(), request.getRequester().getId(), request.getSupportArea());
		// Under the lock, so a session booked meanwhile (a second tab, a confirmed proposal) counts: a match books its
		// next session once the one ahead has ended or been cancelled.
		if (upcomingSession(request).isPresent()) {
			throw new ConflictException(Texts.forRequest("error.peerSessionAlreadyBooked"));
		}
		// Read again under the lock: a peer mentoring ended meanwhile has committed by now (it takes the same lock).
		if (mentorshipRequestRepository.findStatusById(request.getId())
				.filter(MentorshipRequestStatus.ACCEPTED::equals).isEmpty()) {
			throw new InvalidRequestException(Texts.forRequest("error.sessionNeedsAcceptedRequest"));
		}
		// A time proposed for the peer match waits for both students (proposing takes the same lock); booking another
		// one now would leave it unconfirmable.
		if (meetingProposalRepository.existsByMentorshipRequestIdAndStatusAndScheduledAtAfter(request.getId(),
				MeetingProposalStatus.PENDING, Instant.now())) {
			throw new ConflictException(Texts.forRequest("error.peerProposalPending"));
		}
		MentorAvailabilitySlot slot = mentorAvailabilitySlotRepository.findById(booking.slotId())
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.peerSlotUnavailable")));
		if (!slot.getMentor().getId().equals(request.getMentor().getId())) {
			throw new InvalidRequestException(Texts.forRequest("error.peerSlotUnavailable"));
		}
		if (slot.getStartsAt().isBefore(MeetingSlotTimes.earliestBookable())) {
			throw new InvalidRequestException(Texts.forRequest("error.slotTooSoon"));
		}
		if (mentorSlotHolds.isTaken(request.getMentor().getId(), slot.getStartsAt())) {
			throw new InvalidRequestException(Texts.forRequest("error.peerSlotUnavailable"));
		}
		if (peer && peerBusyTimes.of(request.getMentor(), request.getRequester(), request.getId()).stream()
				.anyMatch(taken -> taken.overlaps(slot))) {
			throw new ConflictException(Texts.forRequest("error.peerSlotClash"));
		}

		Meeting savedMeeting = meetingRepository.saveAndFlush(withPlace(Meeting.forMentorshipRequest(request, slot)));
		notificationService.create(
				request.getMentor(),
				NotificationCategory.MEETING_CHANGE,
				Texts.get(request.getMentor(), "notification.meetingPlanned.title"),
				Texts.get(request.getMentor(), "notification.slotBooked.body", request.getRequester().getFullName()),
				"/mentor-dashboard/calendar");
		return MeetingResponse.fromEntity(savedMeeting);
	}

	private static boolean isPeer(MentorshipRequest request) {
		return PeerTopicCategory.fromText(request.getSupportArea()) != null;
	}

	/**
	 * A peer match takes both students' locks, as its proposals do, so neither is booked elsewhere meanwhile; any other
	 * request takes the mentor's.
	 */
	private void lockFor(UUID mentorId, UUID requesterId, String supportArea) {
		if (PeerTopicCategory.fromText(supportArea) != null) {
			mentorSlotHolds.lockPair(mentorId, requesterId);
		} else {
			mentorSlotHolds.lock(mentorId);
		}
	}

	/** A peer request is accepted only while its mentor has a place left; refused, it stays open. */
	private void requirePlace(MentorshipRequest request, String refusalKey) {
		if (isPeer(request) && mentorProfileService.isFull(request.getMentor().getId())) {
			throw new ConflictException(Texts.forRequest(refusalKey));
		}
	}

	/** Whether a peer match's session at this time would clash with either student's other sessions or held times. */
	private boolean peerClash(MentorshipRequest request, Instant startsAt) {
		if (!isPeer(request)) {
			return false;
		}
		Busy time = Busy.of(startsAt, minutesAt(request, startsAt));
		return peerBusyTimes.of(request.getMentor(), request.getRequester(), request.getId()).stream()
				.anyMatch(taken -> taken.overlaps(time));
	}

	/**
	 * A peer request's picked time that is still ahead. Asked once none of its times was free on the mentor's calendar,
	 * so one still ahead was taken by someone else.
	 */
	private boolean peerPickedTimeAhead(MentorshipRequest request) {
		Instant now = Instant.now();
		return isPeer(request) && ProposedSlots.preferred(request.getRequesterMessage()).stream()
				.map(MeetingSlotTimes::parseMachineSlot)
				.filter(Objects::nonNull)
				.anyMatch(startsAt -> startsAt.isAfter(now));
	}

	/** The request's session that is not cancelled and not over yet, if it has one. */
	private Optional<Meeting> upcomingSession(MentorshipRequest request) {
		return Meeting.upcomingAmong(meetingRepository.findNotCancelledByMentorshipRequestId(request.getId()),
				Instant.now());
	}

	/** The mentor's own slot length when the time is one of their slots (a peer request's picked time). */
	private int minutesAt(MentorshipRequest request, Instant startsAt) {
		return mentorAvailabilitySlotRepository
				.findFirstByMentorIdAndStartsAt(request.getMentor().getId(), startsAt)
				.map(MentorAvailabilitySlot::getDurationMinutes)
				.orElse(MentorSlotHolds.DEFAULT_MINUTES);
	}

	/**
	 * Under the same rule as {@link #findById(UUID, UUID)}, with e-mails only where {@link MentorEmailAccess}
	 * allows.
	 */
	@Transactional(readOnly = true)
	public List<MentorProfileResponse> findAlternatives(UUID id, UUID actorId) {
		MentorshipRequest request = requireReadable(id, actorId);
		UUID current = request.getMentor().getId();
		List<MentorProfileResponse> alternatives = request.getProgram() == null
				? mentorProfileService.findAllExcept(current)
				: mentorProfileService.findAmongExcept(
						menteeProgramService.acceptedMentorIds(request.getProgram().getId()), current);
		return mentorEmailAccess.asSeenBy(actorId, alternatives);
	}

	private void saveRecommendationSnapshot(
			MentorshipRequest request,
			RecommendationSnapshotSubmission snapshot) {
		long selectedCount = snapshot.recommendations().stream().filter(item -> item.selected()).count();
		boolean selectedMentorMatches = snapshot.recommendations().stream()
				.anyMatch(item -> item.selected() && item.mentorId().equals(request.getMentor().getId()));
		Set<Integer> ranks = snapshot.recommendations().stream().map(item -> item.rank()).collect(Collectors.toSet());
		Set<UUID> mentorIds = snapshot.recommendations().stream().map(item -> item.mentorId())
				.collect(Collectors.toSet());
		if (selectedCount != 1 || !selectedMentorMatches) {
			throw new InvalidRequestException("Recommendation snapshot must select the request mentor exactly once");
		}
		if (ranks.size() != snapshot.recommendations().size()
				|| mentorIds.size() != snapshot.recommendations().size()) {
			throw new InvalidRequestException("Recommendation snapshot ranks and mentors must be unique");
		}

		Map<UUID, MentorProfileResponse> canonicalMentors = mentorProfileService.findAll().stream()
				.collect(Collectors.toMap(MentorProfileResponse::id, Function.identity()));
		if (!canonicalMentors.keySet().containsAll(mentorIds)) {
			throw new InvalidRequestException("Recommendation snapshot contains an unknown mentor");
		}

		MentorshipRequestRecommendationRun run = MentorshipRequestRecommendationRun.fromSubmission(request, snapshot);

		List<MentorshipRequestRecommendationItem> items = snapshot.recommendations().stream()
				.map(submission -> {
					MentorProfileResponse canonicalMentor = Objects.requireNonNull(
							canonicalMentors.get(submission.mentorId()),
							"every snapshot mentor was checked to be a known mentor above");
					return MentorshipRequestRecommendationItem.fromSubmission(
							run, submission, domainLookupService.requireUser(submission.mentorId()), canonicalMentor,
							submission.evidence().stream()
									.map(evidence -> toValidatedEvidenceSnapshot(canonicalMentor, evidence))
									.toList());
				})
				.toList();
		run.replaceRecommendations(items);
		recommendationRunRepository.saveAndFlush(run);
	}

	private RecommendationEvidenceSnapshot toValidatedEvidenceSnapshot(
			MentorProfileResponse mentor, RecommendationEvidenceSubmission submission) {
		MentorEvidenceResponse canonical = mentor.recommendationEvidence().stream()
				.filter(evidence -> evidence.category().equals(TextUtils.trim(submission.category()))
						&& evidence.claim().equals(TextUtils.trim(submission.claim()))
						&& evidence.quote().equals(TextUtils.trim(submission.quote()))
						&& java.util.Objects.equals(evidence.sourcePage(), submission.sourcePage())
						&& evidence.profileVersion().equals(TextUtils.trim(submission.profileVersion())))
				.findFirst()
				.orElseThrow(() -> new InvalidRequestException(
						"Recommendation evidence must come from the mentor's confirmed profile"));
		return RecommendationEvidenceSnapshot.fromEvidence(canonical);
	}

	private MentorshipRequest requireReadable(UUID id, UUID actorId) {
		MentorshipRequest request = requireRequest(id);
		if (!isReadableBy(request, domainLookupService.requireUser(actorId))) {
			throw new ResourceNotFoundException("Mentorship request not found: " + id);
		}
		return request;
	}

	/** Its mentor, a member of its startup's team, an admin, or a coordinator of the startup's program. */
	boolean isReadableBy(MentorshipRequest request, AppUser actor) {
		return takesPartIn(request, actor)
				|| startupAccessService.isTeamOrStaff(actor, request.getOrganization().getId());
	}

	private MentorshipRequest requireRequest(UUID id) {
		return mentorshipRequestRepository.findById(id)
				.orElseThrow(() -> new ResourceNotFoundException("Mentorship request not found: " + id));
	}

	private MentorshipRequestRepository.Parties requireParties(UUID id) {
		return mentorshipRequestRepository.findPartiesById(id)
				.orElseThrow(() -> new ResourceNotFoundException("Mentorship request not found: " + id));
	}

	/**
	 * The request, for a change of its status. Its row is locked before it is loaded, so an answer or a withdrawal
	 * that came first is read here, not written over; {@link #lockFor}, where needed, comes before this.
	 */
	private MentorshipRequest requireForUpdate(UUID id) {
		return mentorshipRequestRepository.findForUpdate(id)
				.orElseThrow(() -> new ResourceNotFoundException("Mentorship request not found: " + id));
	}

	private static boolean allowsMessaging(MentorshipRequestStatus status) {
		return status == MentorshipRequestStatus.PENDING
				|| status == MentorshipRequestStatus.MORE_INFO_REQUESTED
				|| status == MentorshipRequestStatus.COUNTER_PROPOSED
				|| status == MentorshipRequestStatus.ACCEPTED;
	}

	private void saveMessage(
			MentorshipRequest request,
			AppUser author,
			MentorshipRequestMessageType messageType,
			String body) {
		mentorshipRequestMessageRepository.saveAndFlush(
				MentorshipRequestMessage.create(request, author, messageType, body));
		// Writing a message means the author has read everything before it.
		request.markReadBy(author, Instant.now());
	}

	// The mentor, or anyone on the startup's team: the team shares one read mark.
	private static boolean takesPartIn(MentorshipRequest request, AppUser user) {
		if (user.getId().equals(request.getMentor().getId())) {
			return true;
		}
		return user.getOrganization() != null
				&& user.getOrganization().getId().equals(request.getOrganization().getId());
	}

	/**
	 * An accept that names no time (the quick accept on the mentor home) books the first time the mentee picked
	 * that is still ahead and free on the mentor's calendar, so the mentee isn't asked to pick again. Free means not
	 * booked and not held by another open request: this one is no longer open, so its own hold doesn't count, and a
	 * time whose hold ran out may have been picked by someone else meanwhile.
	 */
	private @Nullable Instant firstOpenPreferredSlot(MentorshipRequest request) {
		Instant now = Instant.now();
		return ProposedSlots.preferred(request.getRequesterMessage()).stream()
				.map(MeetingSlotTimes::parseMachineSlot)
				.filter(Objects::nonNull)
				.filter(startsAt -> startsAt.isAfter(now))
				.filter(startsAt -> !mentorSlotHolds.isTaken(request.getMentor().getId(), startsAt))
				.findFirst()
				.orElse(null);
	}

	private void ensureMeetingForAccepted(MentorshipRequest request, @Nullable Instant scheduledAt) {
		Meeting meeting = upcomingSession(request).orElse(null);
		if (meeting == null) {
			if (scheduledAt == null) {
				return;
			}
			// A typed time may lie in the past, in an İŞKUR day the mentor already sent.
			if (isPeer(request)) {
				iskurDayLock.requireMentoringOpen(request.getMentor().getId(), scheduledAt);
			}
			int minutes = minutesAt(request, scheduledAt);
			meeting = meetingRepository.saveAndFlush(withPlace(Meeting.forLoggedEntry(
					request,
					scheduledAt,
					minutes,
					Meeting.agendaFor(request),
					null,
					null,
					MeetingStatus.SCHEDULED,
					null,
					false)));
		}
		documentRequestService.copyFromRequestToMeeting(request, meeting);
	}

	/**
	 * A face-to-face session takes the mentor's place as it is when booked, so a later change to it does not move
	 * sessions already planned. A mentor who has cleared theirs since leaves the place named on the request, which
	 * the meeting starts with. Only peer mentors name a place, so other requests are unchanged.
	 */
	private Meeting withPlace(Meeting meeting) {
		MentorshipRequest request = meeting.getMentorshipRequest();
		if (request.getMeetingMode() == MeetingMode.IN_PERSON) {
			@Nullable
			String current = mentorProfileService.meetingPlaceOf(request.getMentor().getId());
			if (current != null) {
				meeting.setPlace(current);
			}
		}
		return meeting;
	}

	private MentorshipRequestResponse toResponse(MentorshipRequest request) {
		List<MentorshipRequestMessageResponse> messages = mentorshipRequestMessageRepository
				.findByRequestIdOrderByCreatedAtAsc(request.getId())
				.stream()
				.map(MentorshipRequestMessageResponse::fromEntity)
				.toList();
		RecommendationSnapshotResponse recommendationSnapshot = recommendationRunRepository
				.findByRequestId(request.getId())
				.map(RecommendationSnapshotResponse::fromEntity)
				.orElse(null);
		return MentorshipRequestResponse.fromEntity(request, messages, recommendationSnapshot);
	}

	// Lists are polled (phone Mesajlar every 15 s), so messages and snapshots load once for the whole list.
	private List<MentorshipRequestResponse> toResponses(List<MentorshipRequest> requests) {
		if (requests.isEmpty()) {
			return List.of();
		}
		List<UUID> ids = requests.stream().map(MentorshipRequest::getId).toList();
		Map<UUID, List<MentorshipRequestMessageResponse>> messages = mentorshipRequestMessageRepository
				.findByRequestIdInOrderByCreatedAtAsc(ids)
				.stream()
				.collect(Collectors.groupingBy(
						message -> message.getRequest().getId(),
						Collectors.mapping(MentorshipRequestMessageResponse::fromEntity, Collectors.toList())));
		Map<UUID, RecommendationSnapshotResponse> snapshots = recommendationRunRepository.findByRequestIdIn(ids)
				.stream()
				.collect(Collectors.toMap(run -> run.getRequest().getId(), RecommendationSnapshotResponse::fromEntity));
		return requests.stream()
				.map(request -> MentorshipRequestResponse.fromEntity(
						request,
						messages.getOrDefault(request.getId(), List.of()),
						snapshots.get(request.getId())))
				.toList();
	}

	/**
	 * A peer request stores its category's code; the mentor reads the category's name in their language instead. A
	 * startup's support area is free text and stays as written.
	 */
	private static String topicLabel(AppUser reader, String supportArea) {
		return PeerTopicCategory.labelOf(supportArea, category -> Texts.get(reader, "peerTopic." + category.name()));
	}
}
