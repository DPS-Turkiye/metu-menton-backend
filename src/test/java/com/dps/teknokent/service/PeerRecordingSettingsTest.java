package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PeerRecordingSettingsTest {

	private static final MeetingProviderStatus PROVIDER = new MeetingProviderStatus("https://vexa.test", "key");
	private static final MeetingProviderStatus NO_PROVIDER = new MeetingProviderStatus("https://vexa.test", "");

	@Test
	void offUntilTheSwitchTheBotAndTheProviderAreAllThere() {
		assertThat(new PeerRecordingSettings("", "", PROVIDER, "").available()).isFalse();
		assertThat(new PeerRecordingSettings("false", "true", PROVIDER, "").available()).isFalse();
		assertThat(new PeerRecordingSettings("true", "false", PROVIDER, "").available()).isFalse();
		assertThat(new PeerRecordingSettings("true", "true", NO_PROVIDER, "").available()).isFalse();
		assertThat(new PeerRecordingSettings("true", "", PROVIDER, "").available()).isTrue();
		assertThat(new PeerRecordingSettings(" TRUE ", "true", PROVIDER, "").available()).isTrue();
	}

	@Test
	void keepsARecordingNinetyDaysUnlessToldOtherwise() {
		assertThat(new PeerRecordingSettings("", "", PROVIDER, "").retention()).isEqualTo(Duration.ofDays(90));
		assertThat(new PeerRecordingSettings("", "", PROVIDER, " 30 ").retention()).isEqualTo(Duration.ofDays(30));
	}

	@ParameterizedTest
	@ValueSource(strings = { "0", "-5", "ninety", "1.5" })
	void refusesToStartWithARetentionThatIsNotAPositiveNumberOfDays(String days) {
		assertThatThrownBy(() -> new PeerRecordingSettings("", "", PROVIDER, days))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("PEER_RECORDING_RETENTION_DAYS");
	}
}
