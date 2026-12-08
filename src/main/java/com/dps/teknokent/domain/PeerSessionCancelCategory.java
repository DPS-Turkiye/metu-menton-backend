package com.dps.teknokent.domain;

/**
 * Why a peer session was called off. A student picks one of the first four; there is deliberately no health category,
 * so nobody is asked for health detail (someone who is ill picks PERSONAL). MENTORING_ENDED is never picked: it marks
 * the sessions cancelled along with their mentoring.
 */
public enum PeerSessionCancelCategory {
	EXAM_OR_CLASS,
	PERSONAL,
	MENTOR_UNAVAILABLE,
	OTHER,
	MENTORING_ENDED;

	/** Whether a student may give this reason when cancelling one session. */
	public boolean selectable() {
		return this != MENTORING_ENDED;
	}
}
