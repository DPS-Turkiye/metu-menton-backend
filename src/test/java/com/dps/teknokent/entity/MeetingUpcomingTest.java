package com.dps.teknokent.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.MeetingStatus;

class MeetingUpcomingTest {

	private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");

	@Test
	void aSessionIsAheadUntilItEndsUnlessItWasCancelled() {
		assertThat(session("2026-12-19T09:00:00Z", MeetingStatus.SCHEDULED).isUpcomingAt(NOW)).isTrue();
		assertThat(session("2026-12-18T11:30:00Z", MeetingStatus.SCHEDULED).isUpcomingAt(NOW)).isTrue();
		assertThat(session("2026-12-18T11:15:00Z", MeetingStatus.SCHEDULED).isUpcomingAt(NOW)).isFalse();
		assertThat(session("2026-12-19T09:00:00Z", MeetingStatus.CANCELLED).isUpcomingAt(NOW)).isFalse();
	}

	@Test
	void theSessionAheadIsFoundAmongPastAndCancelledOnes() {
		Meeting past = session("2026-12-11T09:00:00Z", MeetingStatus.SCHEDULED);
		Meeting cancelled = session("2026-12-19T09:00:00Z", MeetingStatus.CANCELLED);
		Meeting ahead = session("2026-12-20T09:00:00Z", MeetingStatus.SCHEDULED);

		assertThat(Meeting.upcomingAmong(List.of(past, cancelled, ahead), NOW)).containsSame(ahead);
		assertThat(Meeting.upcomingAmong(List.of(past, cancelled), NOW)).isEmpty();
	}

	private static Meeting session(String startsAt, MeetingStatus status) {
		Meeting meeting = new Meeting();
		meeting.setScheduledAt(Instant.parse(startsAt));
		meeting.setDurationMinutes(45);
		meeting.setStatus(status);
		return meeting;
	}
}
