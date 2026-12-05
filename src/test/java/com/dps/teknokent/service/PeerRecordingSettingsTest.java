package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PeerRecordingSettingsTest {

	private static final MeetingProviderStatus PROVIDER = new MeetingProviderStatus("https://vexa.test", "key");
	private static final MeetingProviderStatus NO_PROVIDER = new MeetingProviderStatus("https://vexa.test", "");

	@Test
	void offUntilTheSwitchTheBotAndTheProviderAreAllThere() {
		assertThat(settings("", "true", PROVIDER).available()).isFalse();
		assertThat(settings("false", "true", PROVIDER).available()).isFalse();
		assertThat(settings("true", "false", PROVIDER).available()).isFalse();
		assertThat(settings("true", "", PROVIDER).available()).isFalse();
		assertThat(settings("true", "true", NO_PROVIDER).available()).isFalse();
		assertThat(settings("true", "true", PROVIDER).available()).isTrue();
		assertThat(settings(" TRUE ", "true", PROVIDER).available()).isTrue();
	}

	@Test
	void keepsARecordingNinetyDaysUnlessToldOtherwise() {
		assertThat(new PeerRecordingSettings("", "", PROVIDER, "", "", "").retention()).isEqualTo(Duration.ofDays(90));
		assertThat(new PeerRecordingSettings("", "", PROVIDER, " 30 ", "", "").retention())
				.isEqualTo(Duration.ofDays(30));
	}

	@ParameterizedTest
	@ValueSource(strings = { "0", "-5", "ninety", "1.5" })
	void refusesToStartWithARetentionThatIsNotAPositiveNumberOfDays(String days) {
		assertThatThrownBy(() -> new PeerRecordingSettings("", "", PROVIDER, days, "", ""))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("PEER_RECORDING_RETENTION_DAYS");
	}

	@Test
	void bySettingNothingTheBotRunsOnWeekdaysFromEightToNineIstanbulTime() {
		PeerRecordingSettings settings = new PeerRecordingSettings("", "", PROVIDER, "", "", "");
		// Monday 7 Dec 2026; Istanbul is UTC+3.
		assertThat(settings.withinHours(Instant.parse("2026-12-07T05:00:00Z"), 60)).isTrue();
		assertThat(settings.withinHours(Instant.parse("2026-12-07T17:00:00Z"), 60)).isTrue();
		assertThat(settings.withinHours(Instant.parse("2026-12-07T04:59:00Z"), 30)).isFalse();
		assertThat(settings.withinHours(Instant.parse("2026-12-07T17:30:00Z"), 45)).isFalse();
		// Saturday.
		assertThat(settings.withinHours(Instant.parse("2026-12-05T09:00:00Z"), 30)).isFalse();
	}

	@Test
	void theDaysAndHoursCanBeSetToAnotherWindow() {
		PeerRecordingSettings settings = new PeerRecordingSettings("", "", PROVIDER, "", "sat,MON-TUE", "10:00-12:00");
		assertThat(settings.withinHours(Instant.parse("2026-12-05T07:00:00Z"), 60)).isTrue();
		assertThat(settings.withinHours(Instant.parse("2026-12-08T07:00:00Z"), 60)).isTrue();
		assertThat(settings.withinHours(Instant.parse("2026-12-09T07:00:00Z"), 60)).isFalse();
		assertThat(settings.withinHours(Instant.parse("2026-12-07T06:00:00Z"), 60)).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = { "MONDAY", "MON-", "XYZ", "MON-TUE-WED" })
	void refusesToStartWithDaysItCannotRead(String days) {
		assertThatThrownBy(() -> new PeerRecordingSettings("", "", PROVIDER, "", days, ""))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("PEER_RECORDING_DAYS");
	}

	@ParameterizedTest
	@ValueSource(strings = { "08:00", "21:00-08:00", "8-21", "08:00-25:00" })
	void refusesToStartWithHoursItCannotRead(String hours) {
		assertThatThrownBy(() -> new PeerRecordingSettings("", "", PROVIDER, "", "", hours))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("PEER_RECORDING_HOURS");
	}

	private static PeerRecordingSettings settings(String enabled, String botEnabled, MeetingProviderStatus provider) {
		return new PeerRecordingSettings(enabled, botEnabled, provider, "", "", "");
	}
}
