package com.dps.teknokent.domain;

/**
 * The coordinator home's "Yardıma ihtiyacı olanlar" (21 Dec): a student with no login and no activity for the
 * program's days, a student who missed peer sessions ("Gelmedi") lately, an İŞKUR intern who logged too few team hours
 * last week, and a team leader who has left a member's team or 1:1 message without a reply.
 */
public enum CoordinatorWarningKind {
	INACTIVE_STUDENT,
	NO_SHOW,
	ISKUR_HOURS_BEHIND,
	UNANSWERED_MESSAGE
}
