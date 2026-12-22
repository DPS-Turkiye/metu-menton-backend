package com.dps.teknokent.service;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.PeerMeetingReport;
import com.dps.teknokent.repository.PeerMeetingReportRepository;

import lombok.RequiredArgsConstructor;

/**
 * How long sessions lasted, for the program reports and the achievement badges: the length in the peer mentor's sent
 * report, or the planned one without it. Preparation and follow-up are left out: they are mentoring work, which the
 * weekly log counts, but not session time. A draft stays its mentor's, so it changes nothing here.
 */
@Component
@RequiredArgsConstructor
class SessionMinutes {

	private final PeerMeetingReportRepository reports;

	/** Reads the reports of {@code meetings} once and answers for each of them. */
	ToIntFunction<Meeting> of(Collection<Meeting> meetings) {
		List<UUID> ids = meetings.stream().map(Meeting::getId).toList();
		Map<UUID, Integer> reported = ids.isEmpty()
				? Map.of()
				: reports.findByMeetingIdIn(ids).stream()
						.filter(PeerMeetingReportService::sent)
						.filter(report -> report.getActualDurationMinutes() != null)
						.collect(Collectors.toMap(PeerMeetingReport::getMeetingId,
								PeerMeetingReport::getActualDurationMinutes, Math::max));
		return meeting -> reported.getOrDefault(meeting.getId(),
				Objects.requireNonNullElse(meeting.getDurationMinutes(), 0));
	}
}
