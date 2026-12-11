package com.dps.teknokent.domain;

/**
 * Where a peer session stands for the program's staff. A session still ahead is {@link #PLANNED}; once it has
 * started it is what its mentor marked, or {@link #UNMARKED} until they do.
 */
public enum PeerSessionState {
	PLANNED,
	HELD,
	NO_SHOW,
	UNMARKED,
	CANCELLED
}
