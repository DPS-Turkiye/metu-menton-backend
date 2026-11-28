package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;

class MentoringSideTest {

	@Test
	void aMentorListsTheMentorSide() {
		assertThat(MentoringSide.mentorByDefault(withRole(UserRole.MENTOR))).isTrue();
	}

	@Test
	void aTeamMemberListsTheTeamSide() {
		assertThat(MentoringSide.mentorByDefault(withRole(UserRole.MENTEE))).isFalse();
	}

	@Test
	void anAccountThatMentorsWithoutBeingMentoredListsTheMentorSide() {
		AppUser coordinator = withRole(UserRole.COORDINATOR);
		coordinator.grant(UserRole.MENTOR, PermissionSource.ADMIN, Instant.now());

		assertThat(MentoringSide.mentorByDefault(coordinator)).isTrue();
	}

	@Test
	void anAccountOnBothSidesListsTheTeamSideUnlessItNamesOne() {
		AppUser both = withRole(UserRole.MENTEE);
		both.grant(UserRole.MENTOR, PermissionSource.ADMIN, Instant.now());

		assertThat(MentoringSide.mentorByDefault(both)).isFalse();
	}

	@Test
	void anAccountOnNeitherSideListsTheTeamSide() {
		assertThat(MentoringSide.mentorByDefault(withRole(UserRole.COORDINATOR))).isFalse();
	}

	private static AppUser withRole(UserRole role) {
		AppUser user = new AppUser();
		user.setRole(role);
		return user;
	}
}
