package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class IskurWeekReminderSettingsTest {

	@Test
	void keepsTheConfiguredDays() {
		assertThat(new IskurWeekReminderSettings(5).waitDays()).isEqualTo(5);
	}

	@Test
	void neverLetsAWeekCountAsLateTheDayItIsSent() {
		assertThat(new IskurWeekReminderSettings(0).waitDays()).isEqualTo(1);
	}
}
