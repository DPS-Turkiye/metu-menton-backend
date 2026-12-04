package com.dps.teknokent.domain;

import org.jspecify.annotations.Nullable;

/** How a peer meeting is held ("Yüz yüze" / "Çevrim içi"): picked by the student on the request, then reported. */
public enum PeerMeetingFormat {
	IN_PERSON,
	ONLINE;

	/** The format a request's meeting mode names; null when it names none (older requests). */
	public static @Nullable PeerMeetingFormat of(@Nullable MeetingMode mode) {
		if (mode == null) {
			return null;
		}
		return switch (mode) {
		case IN_PERSON -> IN_PERSON;
		case ONLINE -> ONLINE;
		case NO_PREFERENCE -> null;
		};
	}

	public MeetingMode mode() {
		return this == IN_PERSON ? MeetingMode.IN_PERSON : MeetingMode.ONLINE;
	}
}
