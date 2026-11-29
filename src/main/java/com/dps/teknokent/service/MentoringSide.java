package com.dps.teknokent.service;

import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;

/** Which side of mentoring a signed-in caller's list means when it names none. */
final class MentoringSide {

	private MentoringSide() {
	}

	/**
	 * The mentor side when the primary role is mentor, or when the account mentors without being mentored; else the
	 * team side. An account on both sides names the other one explicitly, as the frontend's screens do.
	 */
	static boolean mentorByDefault(AppUser user) {
		return user.getRole() == UserRole.MENTOR || (!user.has(UserRole.MENTEE) && user.has(UserRole.MENTOR));
	}
}
