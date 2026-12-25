package com.dps.teknokent.domain;

/** Whether a management summary carries the program's İŞKUR numbers for this reader, and why not. */
public enum IskurSummaryAccess {
	AVAILABLE,
	/** The program runs İŞKUR, but the reader does not run all of it: a total of some units would mislead. */
	NOT_AVAILABLE_TO_YOU,
	/** The program has no İŞKUR. */
	NOT_IN_PROGRAM
}
