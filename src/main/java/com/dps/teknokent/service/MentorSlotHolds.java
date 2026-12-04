package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.repository.AppUserRepository;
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
 */
@Service
@RequiredArgsConstructor
public class MentorSlotHolds {

	private static final Set<MentorshipRequestStatus> OPEN = EnumSet.allOf(MentorshipRequestStatus.class).stream()
			.filter(MentorshipRequestStatus::isOpen)
			.collect(Collectors.toCollection(() -> EnumSet.noneOf(MentorshipRequestStatus.class)));

	/** How long a pending peer request keeps its picked time from others: 48 hours. */
	public static final Duration HOLD_FOR = Duration.ofDays(2);

	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MeetingRepository meetingRepository;
	private final MentorAvailabilitySlotRepository mentorAvailabilitySlotRepository;
	private final AppUserRepository appUserRepository;

	/**
	 * Locks the mentor's row until the caller's transaction ends, so two people taking the same time at once can't
	 * both pass the check. Every path that takes a time calls it before checking.
	 */
	@Transactional
	public void lock(UUID mentorId) {
		appUserRepository.findByIdForUpdate(mentorId);
	}

	/** The start times the mentor's open peer requests sent in the last {@link #HOLD_FOR} hold, to the minute. */
	@Transactional(readOnly = true)
	public Set<Instant> heldTimes(UUID mentorId) {
		Instant since = Instant.now().minus(HOLD_FOR);
		return mentorshipRequestRepository.findByMentorIdAndStatusIn(mentorId, OPEN).stream()
				.filter(request -> PeerTopicCategory.fromCode(request.getSupportArea()) != null)
				.filter(request -> request.getCreatedAt().isAfter(since))
				.map(request -> ProposedSlots.preferred(request.getRequesterMessage()).stream().findFirst())
				.flatMap(Optional::stream)
				.map(MeetingSlotTimes::parseMachineSlot)
				.filter(Objects::nonNull)
				.collect(Collectors.toUnmodifiableSet());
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
