package com.dps.teknokent.domain;

/** Whether an intern has been told about the team they are placed in now ("Ekipleri duyur"). */
public enum IskurAnnouncementState {
	/** Never told about a team. */
	NOT_TOLD,
	/** Told about another team, or one that is gone. */
	TEAM_CHANGED,
	TOLD,
	/** No longer an approved intern of the program: announcing skips them. */
	NOT_AN_INTERN;

	/** Whether the next announcement reaches them. */
	public boolean isDue() {
		return this == NOT_TOLD || this == TEAM_CHANGED;
	}
}
