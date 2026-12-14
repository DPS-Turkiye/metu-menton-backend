package com.dps.teknokent.domain;

/**
 * Narrows a program's participant statistics to the people a coordinator may want to match by hand. A session counts
 * as mentoring when it was booked and neither cancelled nor marked "Gelmedi".
 */
public enum ParticipantActivityFilter {
	/** Everyone. */
	ALL,
	/** No session as a mentee. */
	NOT_TAKING,
	/** Peer mentors with no session as a mentor. */
	NOT_GIVING,
	/** No session as a mentee and none as a mentor. */
	NEITHER
}
