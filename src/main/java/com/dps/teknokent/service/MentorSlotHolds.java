package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.entity.MeetingProposal;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingProposalRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.ProposedSlots;

import lombok.RequiredArgsConstructor;

/**
 * A time a student picked from a peer mentor's free hours when sending a request stays theirs while the request is
 * open, so no one else can pick it and the mentor's hour edits keep it; acceptance then books it. Times are compared,
 * not slot ids, because the mentor's unbooked slots are rebuilt when their weekly hours change.
 *
 * <p>A hold lasts {@link #HOLD_FOR} from the request: a mentor who doesn't answer doesn't keep the hour from others for
 * good. Accepting later still books the time if no one has taken it meanwhile.
 *
 * <p>Only peer requests hold, and only their one picked time: their topic code is written by
 * {@link PeerMentoringService} alone (a caller's own request may not use one), so the free-text times a startup's
 * request lists, or a forged list of times, hold nothing.
 *
 * <p>A time proposed for a peer match's session (by its coordinator or one of the two students) holds too, while it
 * waits for answers and has not started: it is the match's to confirm.
 */
@Service
@RequiredArgsConstructor
public class MentorSlotHolds {

	private static final Set<MentorshipRequestStatus> OPEN = EnumSet.allOf(MentorshipRequestStatus.class).stream()
			.filter(MentorshipRequestStatus::isOpen)
			.collect(Collectors.toCollection(() -> EnumSet.noneOf(MentorshipRequestStatus.class)));

	/** How long a pending peer request keeps its picked time from others: 48 hours. */
	public static final Duration HOLD_FOR = Duration.ofDays(2);

	/** A meeting's length when its time is not one of the mentor's slots (any more). */
	public static final int DEFAULT_MINUTES = 45;

	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MeetingRepository meetingRepository;
	private final MentorAvailabilitySlotRepository mentorAvailabilitySlotRepository;
	private final AppUserRepository appUserRepository;
	private final MeetingProposalRepository meetingProposalRepository;

	/**
	 * Locks the mentor's row until the caller's transaction ends, so two people taking the same time at once can't
	 * both pass the check. Every path that takes a time calls it before checking.
	 */
	@Transactional
	public void lock(UUID mentorId) {
		appUserRepository.findByIdForUpdate(mentorId);
	}

	/**
	 * Locks both students of a peer match, the lower id first, so taking a time that has to suit both waits for any
	 * other path that books either of them (a student can also be someone's mentor). The fixed order keeps two such
	 * paths from waiting on each other; a row the transaction already holds is taken again at no cost.
	 */
	@Transactional
	public void lockPair(UUID mentorId, UUID studentId) {
		Stream.of(mentorId, studentId).distinct().sorted().forEach(appUserRepository::findByIdForUpdate);
	}

	/**
	 * The start times the mentor's open peer requests sent in the last {@link #HOLD_FOR} hold, and those of the
	 * mentor's pending peer proposals, to the minute.
	 */
	@Transactional(readOnly = true)
	public Set<Instant> heldTimes(UUID mentorId) {
		Instant now = Instant.now();
		Set<Instant> held = new HashSet<>();
		mentorshipRequestRepository.findByMentorIdAndStatusIn(mentorId, OPEN).stream()
				.map(request -> heldTime(request, now))
				.flatMap(Optional::stream)
				.forEach(held::add);
		meetingProposalRepository.findPendingPeerByMentorIdIn(List.of(mentorId), now).stream()
				.map(MentorSlotHolds::proposedTime)
				.forEach(held::add);
		return Set.copyOf(held);
	}

	/** {@link #heldTimes(UUID)} for many mentors in one query; a mentor holding nothing is left out. */
	@Transactional(readOnly = true)
	public Map<UUID, Set<Instant>> heldTimes(Collection<UUID> mentorIds) {
		if (mentorIds.isEmpty()) {
			return Map.of();
		}
		Instant now = Instant.now();
		Map<UUID, Set<Instant>> held = new HashMap<>();
		// The cutoff in the query too, so requests whose hold ran out long ago aren't loaded for a whole directory.
		mentorshipRequestRepository.findByMentorIdInAndStatusInAndCreatedAtAfter(mentorIds, OPEN, now.minus(HOLD_FOR))
				.forEach(request -> heldTime(request, now).ifPresent(startsAt -> held
						.computeIfAbsent(request.getMentor().getId(), mentorId -> new HashSet<>()).add(startsAt)));
		meetingProposalRepository.findPendingPeerByMentorIdIn(mentorIds, now)
				.forEach(proposal -> held.computeIfAbsent(proposal.getMentor().getId(), mentorId -> new HashSet<>())
						.add(proposedTime(proposal)));
		return held;
	}

	private static Instant proposedTime(MeetingProposal proposal) {
		return proposal.getScheduledAt().truncatedTo(ChronoUnit.MINUTES);
	}

	/**
	 * The time this request holds at {@code now}, to the minute: an open peer request's one picked time, until
	 * {@link #HOLD_FOR} after it was sent.
	 */
	public static Optional<Instant> heldTime(MentorshipRequest request, Instant now) {
		if (!request.getStatus().isOpen() || PeerTopicCategory.fromCode(request.getSupportArea()) == null
				|| !request.getCreatedAt().isAfter(now.minus(HOLD_FOR))) {
			return Optional.empty();
		}
		return ProposedSlots.preferred(request.getRequesterMessage()).stream()
				.findFirst()
				.map(MeetingSlotTimes::parseMachineSlot);
	}

	/**
	 * The mentors among these with a slot starting in [{@code from}, {@code until}) that is neither booked nor held:
	 * one query for the whole list, and a second only for the mentors some request holds a time of.
	 */
	@Transactional(readOnly = true)
	public Set<UUID> withFreeSlotBetween(Collection<UUID> mentorIds, Instant from, Instant until) {
		if (mentorIds.isEmpty()) {
			return Set.of();
		}
		Set<UUID> unbooked = Set.copyOf(mentorAvailabilitySlotRepository.findMentorIdsWithFreeSlotBetween(mentorIds,
				from, until, MeetingStatus.SCHEDULED));
		Map<UUID, Set<Instant>> held = heldTimes(unbooked);
		if (held.isEmpty()) {
			return unbooked;
		}
		Set<UUID> freeDespiteHolds = mentorAvailabilitySlotRepository
				.findUnbookedSlotsBetween(held.keySet(), from, until, MeetingStatus.SCHEDULED).stream()
				.filter(slot -> !held.getOrDefault(slot.getMentor().getId(), Set.of())
						.contains(slot.getStartsAt().truncatedTo(ChronoUnit.MINUTES)))
				.map(slot -> slot.getMentor().getId())
				.collect(Collectors.toSet());
		return unbooked.stream()
				.filter(mentorId -> !held.containsKey(mentorId) || freeDespiteHolds.contains(mentorId))
				.collect(Collectors.toUnmodifiableSet());
	}

	/** How long a meeting at this time runs: the mentor's slot there, or {@link #DEFAULT_MINUTES} without one. */
	@Transactional(readOnly = true)
	public int minutesAt(UUID mentorId, Instant startsAt) {
		return mentorAvailabilitySlotRepository.findFirstByMentorIdAndStartsAt(mentorId, startsAt)
				.map(MentorAvailabilitySlot::getDurationMinutes)
				.orElse(DEFAULT_MINUTES);
	}

	/** Booked as a meeting, or held by an open peer request. */
	@Transactional(readOnly = true)
	public boolean isTaken(UUID mentorId, Instant startsAt) {
		return takenFor(mentorId).test(startsAt);
	}

	/** {@link #isTaken} for many of one mentor's times, reading the held times once. */
	@Transactional(readOnly = true)
	public Predicate<Instant> takenFor(UUID mentorId) {
		Set<Instant> held = heldTimes(mentorId);
		return startsAt -> held.contains(startsAt.truncatedTo(ChronoUnit.MINUTES))
				|| meetingRepository.existsByMentorIdAndScheduledAtAndStatus(mentorId, startsAt,
						MeetingStatus.SCHEDULED);
	}

	/** The slots a mentee may still pick: far enough ahead, not booked and not held. */
	@Transactional(readOnly = true)
	public List<MentorAvailabilitySlot> freeSlots(UUID mentorId) {
		Predicate<Instant> taken = takenFor(mentorId);
		return mentorAvailabilitySlotRepository
				.findByMentorIdAndStartsAtAfterOrderByStartsAtAsc(mentorId, MeetingSlotTimes.earliestBookable())
				.stream()
				.filter(slot -> !taken.test(slot.getStartsAt()))
				.toList();
	}
}
