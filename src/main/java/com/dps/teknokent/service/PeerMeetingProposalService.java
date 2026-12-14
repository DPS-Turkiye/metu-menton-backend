package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingProposalStatus;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.dto.responses.MentorAvailabilitySlotResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingProposal;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingProposalRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * The times proposed for a peer match's session: the one a coordinator proposes when they pair two students by hand,
 * and a new one either student suggests instead. Each waits for the mentor and the mentee to accept it
 * ({@link MeetingProposalService#accept}); once both have, the session is booked on the match, so it counts like any
 * other session of it. A match has at most one pending proposal (a new one replaces it), and a pending proposal holds
 * its time ({@link MentorSlotHolds}).
 */
@Service
@RequiredArgsConstructor
public class PeerMeetingProposalService {

	/** Where both students answer a proposal and see their sessions. */
	static final String APPOINTMENTS = "/student/appointments";
	/** The coordinator's Mentorluklarım, which opens on Akran eşleşmeleri. */
	static final String COORDINATOR_MATCHES = "/coordinator/mentorships";
	/** How far ahead a time is checked against the two students' other sessions. */
	private static final Duration LOOK_AHEAD = Duration.ofDays(366);

	private final PeerMentoringService peerMentoringService;
	private final MentorshipRequestRepository requests;
	private final MeetingProposalRepository proposals;
	private final MeetingRepository meetings;
	private final MentorAvailabilitySlotRepository slots;
	private final MentorSlotHolds holds;
	private final AppUserRepository users;
	private final NotificationService notifications;

	/**
	 * "Başka saat öner": either student of an accepted peer match suggests one of the mentor's free times for its
	 * session. Their own side counts as accepted; the other student confirms. Anyone else gets a 404.
	 */
	@Transactional
	public void suggest(UUID actorId, UUID requestId, UUID slotId) {
		AppUser student = peerMentoringService.requireStudent(actorId);
		// Checked before the lock, so nobody outside the pair can hold the mentor's row.
		MentorshipRequestRepository.Parties parties = requests.findPartiesById(requestId)
				.filter(found -> PeerTopicCategory.fromText(found.getSupportArea()) != null
						&& (found.getMentorId().equals(student.getId())
								|| found.getRequesterId().equals(student.getId())))
				.orElseThrow(() -> new ResourceNotFoundException("Peer mentoring not found: " + requestId));
		holds.lockPair(parties.getMentorId(), parties.getRequesterId());
		MentorshipRequest request = requests.findForUpdate(requestId)
				.orElseThrow(() -> new ResourceNotFoundException("Peer mentoring not found: " + requestId));
		requireAccepted(request.getStatus());
		requireNoLiveSession(request);
		boolean mentorSide = request.getMentor().getId().equals(student.getId());
		AppUser other = mentorSide ? request.getRequester() : request.getMentor();
		// An erased account keeps its requests but could never answer the new time.
		if (other.getStatus() != UserAccountStatus.APPROVED) {
			throw new ConflictException(Texts.forRequest("error.peerMentoringNotActive"));
		}
		MentorAvailabilitySlot slot = requireFreeSlot(request.getMentor(), request.getRequester(), slotId,
				request.getId());
		MeetingProposal proposal = open(request, student.getId(), slot.getStartsAt(), slot.getDurationMinutes(),
				mentorSide, !mentorSide);
		tell(other, "notification.peerProposalNewTime.title", "notification.peerProposalNewTime.body",
				student.getFullName(), when(proposal, other));
	}

	/**
	 * "Başka saat öner"'s times for either student of an accepted peer match: the mentor's free slots that clear both
	 * students' other sessions and held times (the time the match's own proposal holds is not offered again). Anyone
	 * else gets a 404.
	 */
	@Transactional(readOnly = true)
	public List<MentorAvailabilitySlotResponse> slotsFor(UUID actorId, UUID requestId) {
		AppUser student = peerMentoringService.requireStudent(actorId);
		MentorshipRequest request = requests.findById(requestId)
				.filter(found -> PeerTopicCategory.fromText(found.getSupportArea()) != null
						&& (found.getMentor().getId().equals(student.getId())
								|| found.getRequester().getId().equals(student.getId())))
				.orElseThrow(() -> new ResourceNotFoundException("Peer mentoring not found: " + requestId));
		requireAccepted(request.getStatus());
		requireNoLiveSession(request);
		List<Busy> busy = busyTimes(request.getMentor(), request.getRequester(), request.getId());
		return holds.freeSlots(request.getMentor().getId()).stream()
				.filter(slot -> busy.stream().noneMatch(taken -> taken.overlaps(slot)))
				.map(slot -> new MentorAvailabilitySlotResponse(slot.getId(), slot.getStartsAt(),
						slot.getDurationMinutes(), false))
				.toList();
	}

	/**
	 * The mentor's slots the two may still meet in: free on the mentor's side ({@link MentorSlotHolds#freeSlots}) and
	 * clear of any session or pending proposal of either student, in either role.
	 */
	@Transactional(readOnly = true)
	public List<MentorAvailabilitySlot> freeSlotsFor(AppUser mentor, AppUser mentee) {
		List<Busy> busy = busyTimes(mentor, mentee, null);
		return holds.freeSlots(mentor.getId()).stream()
				.filter(slot -> busy.stream().noneMatch(taken -> taken.overlaps(slot)))
				.toList();
	}

	/**
	 * One of the mentor's slots the two may meet in, once the mentor's row is locked: a 409 when it is not the
	 * mentor's, already taken or held, or when either student has something else then. {@code ownRequestId}'s pending
	 * proposal is about to be replaced, so its time does not count against the new one.
	 */
	MentorAvailabilitySlot requireFreeSlot(AppUser mentor, AppUser mentee, UUID slotId,
			@Nullable UUID ownRequestId) {
		MentorAvailabilitySlot slot = slots.findById(slotId)
				.filter(found -> found.getMentor().getId().equals(mentor.getId()))
				.orElseThrow(() -> new ConflictException(Texts.forRequest("error.peerSlotUnavailable")));
		if (slot.getStartsAt().isBefore(MeetingSlotTimes.earliestBookable())) {
			throw new InvalidRequestException(Texts.forRequest("error.slotTooSoon"));
		}
		if (holds.isTaken(mentor.getId(), slot.getStartsAt())) {
			throw new ConflictException(Texts.forRequest("error.peerSlotUnavailable"));
		}
		if (busyTimes(mentor, mentee, ownRequestId).stream().anyMatch(taken -> taken.overlaps(slot))) {
			throw new ConflictException(Texts.forRequest("error.peerSlotClash"));
		}
		return slot;
	}

	/** A new pending proposal for the match's session, replacing the one it had; the proposer's side may be in. */
	MeetingProposal open(MentorshipRequest request, UUID proposedBy, Instant startsAt, int durationMinutes,
			boolean mentorAccepted, boolean menteeAccepted) {
		closePending(request.getId(), MeetingProposalStatus.WITHDRAWN);
		Instant now = Instant.now();
		MeetingProposal proposal = new MeetingProposal();
		proposal.setId(UUID.randomUUID());
		proposal.setMentorshipRequest(request);
		proposal.setProgramId(request.getProgram() == null ? null : request.getProgram().getId());
		proposal.setOrganization(request.getOrganization());
		proposal.setMentor(request.getMentor());
		proposal.setProposedBy(proposedBy);
		proposal.setScheduledAt(startsAt);
		proposal.setDurationMinutes(durationMinutes);
		proposal.setStatus(MeetingProposalStatus.PENDING);
		if (mentorAccepted) {
			proposal.setMentorAcceptedAt(now);
		}
		if (menteeAccepted) {
			proposal.setTeamAcceptedAt(now);
			proposal.setTeamResponderId(proposedBy);
		}
		return proposals.save(proposal);
	}

	/** Closes the match's pending proposal, if it has one: the match ended, or a new time replaced it. */
	void closePending(UUID requestId, MeetingProposalStatus status) {
		List<MeetingProposal> pending = proposals.findByMentorshipRequestIdAndStatus(requestId,
				MeetingProposalStatus.PENDING);
		pending.forEach(proposal -> proposal.setStatus(status));
		proposals.saveAll(pending);
	}

	/**
	 * Takes both students' locks before a peer match's proposal is read for an answer, as proposing and booking take
	 * them (ending takes the mentor's), so two answers, a new time or an end never cross, and neither student is booked
	 * elsewhere meanwhile. Any other proposal is left alone.
	 */
	void lockMatchOf(UUID proposalId) {
		proposals.findPeerPartiesById(proposalId)
				.ifPresent(parties -> holds.lockPair(parties.getMentorId(), parties.getRequesterId()));
	}

	/**
	 * Both students accepted: the session is booked on the match, under both students' locks, as accepting a student's
	 * request books it. A 409 leaves the proposal pending when the match ended, already has a session, the time has
	 * passed, or either student was booked at that time meanwhile.
	 */
	UUID book(MeetingProposal proposal) {
		MentorshipRequest request = Objects.requireNonNull(proposal.getMentorshipRequest());
		holds.lockPair(request.getMentor().getId(), request.getRequester().getId());
		requireAccepted(requests.findStatusById(request.getId()).orElse(MentorshipRequestStatus.CANCELLED));
		requireNoLiveSession(request);
		if (!proposal.getScheduledAt().isAfter(Instant.now())) {
			throw new ConflictException(Texts.forRequest("error.meetingInPast"));
		}
		Busy time = Busy.of(proposal.getScheduledAt(), proposal.getDurationMinutes());
		if (busyTimes(request.getMentor(), request.getRequester(), request.getId()).stream()
				.anyMatch(taken -> taken.overlaps(time))) {
			throw new ConflictException(Texts.forRequest("error.peerSlotClash"));
		}
		return meetings.saveAndFlush(Meeting.forMentorshipRequest(request, proposal.getScheduledAt(),
				proposal.getDurationMinutes())).getId();
	}

	/** Each student hears the session is booked; a coordinator who proposed it too. */
	void tellConfirmed(MeetingProposal proposal) {
		MentorshipRequest request = Objects.requireNonNull(proposal.getMentorshipRequest());
		AppUser mentor = request.getMentor();
		AppUser mentee = request.getRequester();
		tell(mentor, "notification.peerProposalConfirmed.title", "notification.peerProposalConfirmed.body",
				mentee.getFullName(), when(proposal, mentor));
		tell(mentee, "notification.peerProposalConfirmed.title", "notification.peerProposalConfirmed.body",
				mentor.getFullName(), when(proposal, mentee));
		coordinatorWhoProposed(proposal, request).ifPresent(coordinator -> notifications.create(coordinator,
				NotificationCategory.MEETING_CHANGE,
				Texts.get(coordinator, "notification.peerProposalConfirmed.title"),
				Texts.get(coordinator, "notification.peerProposalConfirmedCoordinator.body", mentor.getFullName(),
						mentee.getFullName(), when(proposal, coordinator)),
				COORDINATOR_MATCHES));
	}

	/** Everyone else on the proposal hears it was turned down: the other student and a coordinator who proposed it. */
	void tellDeclined(MeetingProposal proposal, AppUser decliner) {
		MentorshipRequest request = Objects.requireNonNull(proposal.getMentorshipRequest());
		Stream.of(request.getMentor(), request.getRequester())
				.filter(student -> !student.getId().equals(decliner.getId()))
				.forEach(student -> tell(student, "notification.peerProposalDeclined.title",
						"notification.peerProposalDeclined.body", decliner.getFullName(), when(proposal, student)));
		coordinatorWhoProposed(proposal, request).ifPresent(coordinator -> notifications.create(coordinator,
				NotificationCategory.MEETING_CHANGE,
				Texts.get(coordinator, "notification.peerProposalDeclined.title"),
				Texts.get(coordinator, "notification.peerProposalDeclined.body", decliner.getFullName(),
						when(proposal, coordinator)),
				COORDINATOR_MATCHES));
	}

	private Optional<AppUser> coordinatorWhoProposed(MeetingProposal proposal, MentorshipRequest request) {
		UUID proposer = proposal.getProposedBy();
		if (proposer.equals(request.getMentor().getId()) || proposer.equals(request.getRequester().getId())) {
			return Optional.empty();
		}
		return users.findById(proposer).filter(user -> user.getStatus() == UserAccountStatus.APPROVED);
	}

	private void tell(AppUser student, String titleKey, String bodyKey, Object... args) {
		// An erased account keeps its requests; it gets no notice.
		if (student.getStatus() != UserAccountStatus.APPROVED) {
			return;
		}
		notifications.create(student, NotificationCategory.MEETING_CHANGE, Texts.get(student, titleKey),
				Texts.get(student, bodyKey, args), APPOINTMENTS);
	}

	private static String when(MeetingProposal proposal, AppUser reader) {
		return MeetingSlotTimes.formatForPeople(proposal.getScheduledAt(), reader.getPreferredLanguage());
	}

	private void requireNoLiveSession(MentorshipRequest request) {
		if (meetings.findLiveByMentorshipRequestId(request.getId()).isPresent()) {
			throw new ConflictException(Texts.forRequest("error.peerSessionAlreadyBooked"));
		}
	}

	private static void requireAccepted(MentorshipRequestStatus status) {
		if (status != MentorshipRequestStatus.ACCEPTED) {
			throw new ConflictException(Texts.forRequest("error.peerMentoringNotActive"));
		}
	}

	/**
	 * What either student already has from now on: their sessions as the mentor or as the mentee, and the times
	 * pending proposals hold for them, apart from {@code ownRequestId}'s.
	 */
	private List<Busy> busyTimes(AppUser mentor, AppUser mentee, @Nullable UUID ownRequestId) {
		Instant now = Instant.now();
		// A session that started a while ago may still be running at the first free slot.
		Instant from = now.minus(Duration.ofDays(1));
		Instant until = now.plus(LOOK_AHEAD);
		List<UUID> people = List.of(mentor.getId(), mentee.getId());
		List<UUID> teams = Stream.of(mentor.getOrganization(), mentee.getOrganization())
				.filter(Objects::nonNull)
				.map(Organization::getId)
				.distinct()
				.toList();
		List<Meeting> booked = new ArrayList<>(meetings
				.findByMentorIdInAndStatusAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(people,
						MeetingStatus.SCHEDULED, from, until));
		List<MeetingProposal> proposed = new ArrayList<>(proposals.findPendingPeerByMentorIdIn(people, now));
		if (!teams.isEmpty()) {
			booked.addAll(meetings.findByOrganizationIdInAndStatusAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(
					teams, MeetingStatus.SCHEDULED, from, until));
			proposed.addAll(proposals.findPendingPeerByOrganizationIdIn(teams, now));
		}
		List<Busy> busy = new ArrayList<>();
		booked.forEach(meeting -> busy.add(Busy.of(meeting.getScheduledAt(), meeting.getDurationMinutes())));
		proposed.stream()
				.filter(proposal -> ownRequestId == null
						|| !ownRequestId.equals(Objects.requireNonNull(proposal.getMentorshipRequest()).getId()))
				.forEach(proposal -> busy.add(Busy.of(proposal.getScheduledAt(), proposal.getDurationMinutes())));
		return busy;
	}

	/** A stretch of time someone is taken, [start, end). */
	private record Busy(Instant start, Instant end) {

		static Busy of(Instant start, @Nullable Integer minutes) {
			return new Busy(start, start.plus(Duration.ofMinutes(minutes == null ? MentorSlotHolds.DEFAULT_MINUTES
					: minutes)));
		}

		boolean overlaps(MentorAvailabilitySlot slot) {
			return overlaps(Busy.of(slot.getStartsAt(), slot.getDurationMinutes()));
		}

		boolean overlaps(Busy other) {
			return other.start().isBefore(end) && other.end().isAfter(start);
		}
	}
}
