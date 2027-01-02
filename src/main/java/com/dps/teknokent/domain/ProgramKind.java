package com.dps.teknokent.domain;

import java.util.Set;

/**
 * Who an ODTÜ program is for, read from what it runs: İŞKUR students, or peer mentoring for the others. One program
 * of each kind may run at a time, and a new semester takes over only from the running one of its own kind.
 */
public enum ProgramKind {
	ISKUR,
	PEER_MENTORING,
	/** No peer mentoring: Office Hours alone, or a program of the other edition. */
	OTHER;

	public static ProgramKind of(Set<ProgramFeature> features) {
		if (features.contains(ProgramFeature.ISKUR)) {
			return ISKUR;
		}
		return features.contains(ProgramFeature.PEER_MENTORING) ? PEER_MENTORING : OTHER;
	}
}
