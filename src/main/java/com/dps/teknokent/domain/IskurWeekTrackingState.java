package com.dps.teknokent.domain;

/**
 * Where one intern's week stands, as the coordinators track it: not due (before their placement), not sent (nothing
 * or a draft), waiting for its reviewer, or decided. An objection is shown beside a revision or a rejection.
 */
public enum IskurWeekTrackingState {
	NOT_EXPECTED,
	NOT_SENT,
	WAITING,
	APPROVED,
	REVISION_REQUESTED,
	REJECTED
}
