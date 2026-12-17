package com.dps.teknokent.domain;

import org.jspecify.annotations.Nullable;

/**
 * The İŞKUR channels of rules frame 322:3413 §4, in the order the Mesajlar list shows them: Genel Duyurular (the whole
 * program; only coordinators post), a unit's channel, the program's Liderler odası · Bütün liderler (every team leader
 * and the program's coordinators), the unit's Liderler odası (its team leaders and their unit coordinator, student
 * handbook p.17), a thematic team's channel, and a member's 1:1 with their leader.
 */
public enum IskurChannelKind {
	ANNOUNCEMENTS,
	UNIT,
	ALL_LEADERS,
	LEADERS,
	TEAM,
	LEADER_DIRECT;

	/**
	 * The notification switch that mutes this kind: Genel Duyurular has none, and the one Liderler odası switch covers
	 * both leaders' rooms.
	 */
	public @Nullable IskurChannelKind muteKind() {
		return switch (this) {
		case ANNOUNCEMENTS -> null;
		case ALL_LEADERS -> LEADERS;
		case UNIT, LEADERS, TEAM, LEADER_DIRECT -> this;
		};
	}

	/** Whether a person can turn this kind's switch off. */
	public boolean mutable() {
		return muteKind() == this;
	}
}
