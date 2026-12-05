package com.dps.teknokent.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class MeetingMoveTest {

	private static final Instant AT = Instant.parse("2026-12-08T09:00:00Z");

	@Test
	void anAgreedSessionMovedToAnotherTimeOrLengthNeedsBothConsentsAgain() {
		Meeting longer = agreed();
		longer.moveTo(AT, 60);
		assertThat(longer.getRecordConsentMentorAt()).isNull();
		assertThat(longer.getRecordConsentMenteeAt()).isNull();
		assertThat(longer.isTranscribeRequested()).isFalse();

		Meeting later = agreed();
		later.moveTo(AT.plusSeconds(3600), 45);
		assertThat(later.getScheduledAt()).isEqualTo(AT.plusSeconds(3600));
		assertThat(later.getRecordConsentMenteeAt()).isNull();
	}

	@Test
	void theSameTimeKeepsThemAndAMeetingWithoutConsentsKeepsItsRecordingFlag() {
		Meeting same = agreed();
		same.moveTo(AT, 45);
		assertThat(same.getRecordConsentMentorAt()).isNotNull();
		assertThat(same.isTranscribeRequested()).isTrue();

		Meeting other = new Meeting();
		other.setScheduledAt(AT);
		other.setDurationMinutes(45);
		other.setTranscribeRequested(true);
		other.moveTo(AT.plusSeconds(3600), 45);
		assertThat(other.isTranscribeRequested()).isTrue();
	}

	@Test
	void onceTheBotWasSentAMoveKeepsTheConsentsThatLetEitherPersonDeleteTheRecording() {
		Meeting recorded = agreed();
		recorded.setBotDispatchedAt(AT.minusSeconds(300));
		recorded.moveTo(AT.plusSeconds(86400), 45);
		assertThat(recorded.getScheduledAt()).isEqualTo(AT.plusSeconds(86400));
		assertThat(recorded.getRecordConsentMentorAt()).isNotNull();
		assertThat(recorded.getRecordConsentMenteeAt()).isNotNull();
	}

	private static Meeting agreed() {
		Meeting meeting = new Meeting();
		meeting.setScheduledAt(AT);
		meeting.setDurationMinutes(45);
		meeting.setRecordConsentMentorAt(AT.minusSeconds(86400));
		meeting.setRecordConsentMenteeAt(AT.minusSeconds(86400));
		meeting.setTranscribeRequested(true);
		return meeting;
	}
}
