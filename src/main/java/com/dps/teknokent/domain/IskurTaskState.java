package com.dps.teknokent.domain;

/** How a management report counts an İŞKUR task at the end of its period. */
public enum IskurTaskState {
	/** Finished in the period. */
	DONE,
	/** Given by the end of the period and not finished by then. */
	OPEN,
	/** Open, and past its due date. */
	OVERDUE
}
