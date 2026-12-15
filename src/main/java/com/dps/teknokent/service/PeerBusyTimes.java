package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingProposal;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.MeetingProposalRepository;
import com.dps.teknokent.repository.MeetingRepository;

import lombok.RequiredArgsConstructor;

/**
 * When the two students of a peer match are already taken, so a session between them clashes with neither one's other
 * sessions or held times. Shared by the match's proposals and the student's own "Randevu al".
 */
@Service
@RequiredArgsConstructor
public class PeerBusyTimes {

	/** How far ahead a time is checked against the two students' other sessions. */
	private static final Duration LOOK_AHEAD = Duration.ofDays(366);

	private final MeetingRepository meetings;
	private final MeetingProposalRepository proposals;

	/**
	 * What either student already has from now on: their sessions as the mentor or as the mentee, and the times
	 * pending proposals hold for them, apart from {@code ownRequestId}'s.
	 */
	public List<Busy> of(AppUser mentor, AppUser mentee, @Nullable UUID ownRequestId) {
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
	public record Busy(Instant start, Instant end) {

		public static Busy of(Instant start, @Nullable Integer minutes) {
			return new Busy(start, start.plus(Duration.ofMinutes(minutes == null ? MentorSlotHolds.DEFAULT_MINUTES
					: minutes)));
		}

		public boolean overlaps(MentorAvailabilitySlot slot) {
			return overlaps(Busy.of(slot.getStartsAt(), slot.getDurationMinutes()));
		}

		public boolean overlaps(Busy other) {
			return other.start().isBefore(end) && other.end().isAfter(start);
		}
	}
}
