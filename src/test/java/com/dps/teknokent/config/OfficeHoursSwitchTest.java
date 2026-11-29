package com.dps.teknokent.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.UserRole;

class OfficeHoursSwitchTest {

	@Test
	void whileComingSoonOnlyTheAdminSeesOfficeHours() {
		OfficeHoursSwitch closed = new OfficeHoursSwitch(false);

		assertThat(closed.openFor(List.of(UserRole.MENTEE))).isFalse();
		assertThat(closed.openFor(List.of(UserRole.ACADEMICIAN, UserRole.COORDINATOR))).isFalse();
		assertThat(closed.openFor(List.of(UserRole.COORDINATOR, UserRole.ADMIN))).isTrue();
	}

	@Test
	void switchedOnItIsOpenToEveryone() {
		assertThat(new OfficeHoursSwitch(true).openFor(List.of(UserRole.MENTEE))).isTrue();
	}
}
