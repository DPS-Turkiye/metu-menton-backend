package com.dps.teknokent.service;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.ProposedSlots;

import lombok.RequiredArgsConstructor;

/**
 * A time a mentee picked from the mentor's free hours when sending a request stays theirs while the request is open,
 * so no one else can pick it and the mentor's hour edits keep it; acceptance then books it. Times are compared, not
 * slot ids, because the mentor's unbooked slots are rebuilt when their weekly hours change.
 */
@Service
@RequiredArgsConstructor
public class MentorSlotHolds {

	private static final Set<MentorshipRequestStatus> OPEN = EnumSet.allOf(MentorshipRequestStatus.class).stream()
			.filter(MentorshipRequestStatus::isOpen)
			.collect(Collectors.toCollection(() -> EnumSet.noneOf(MentorshipRequestStatus.class)));

	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MeetingRepository meetingRepository;
	private final MentorAvailabilitySlotRepository mentorAvailabilitySlotRepository;

	/** The start times the mentor's open requests hold. */
	@Transactional(readOnly = true)
	public Set<Instant> heldTimes(UUID mentorId) {
		return mentorshipRequestRepository.findByMentorIdAndStatusIn(mentorId, OPEN).stream()
				.flatMap(request -> ProposedSlots.preferred(request.getRequesterMessage()).stream())
				.map(MeetingSlotTimes::parseMachineSlot)
				.filter(Objects::nonNull)
				.collect(Collectors.toUnmodifiableSet());
	}

	/** Booked as a meeting, or held by an open request. */
	@Transactional(readOnly = true)
	public boolean isTaken(UUID mentorId, Instant startsAt) {
		return meetingRepository.existsByMentorIdAndScheduledAtAndStatus(mentorId, startsAt, MeetingStatus.SCHEDULED)
				|| heldTimes(mentorId).contains(startsAt);
	}

	/** The slots a mentee may still pick: far enough ahead, not booked and not held. */
	@Transactional(readOnly = true)
	public List<MentorAvailabilitySlot> freeSlots(UUID mentorId) {
		Set<Instant> held = heldTimes(mentorId);
		return mentorAvailabilitySlotRepository
				.findByMentorIdAndStartsAtAfterOrderByStartsAtAsc(mentorId, MeetingSlotTimes.earliestBookable())
				.stream()
				.filter(slot -> !held.contains(slot.getStartsAt()))
				.filter(slot -> !meetingRepository.existsByMentorIdAndScheduledAtAndStatus(mentorId,
						slot.getStartsAt(), MeetingStatus.SCHEDULED))
				.toList();
	}
}
