package com.dps.teknokent.domain;

/**
 * Where a peer session's meeting report stands for the staff member looking at the session. Only the weekly summary is
 * reviewed, so a sent meeting report opens once its week's summary is sent ({@link #WITH_WEEKLY_SUMMARY} until then).
 */
public enum PeerSessionReportState {
	/** No report yet, a draft, or one back with its mentor for changes. */
	NOT_SENT,
	/** Sent, but its week's summary is not: it opens with the summary. */
	WITH_WEEKLY_SUMMARY,
	/**
	 * Sent, but filed under no program the viewer reviews (an older report, or another program's): it does not open
	 * here.
	 */
	OUTSIDE_PROGRAM,
	/** Sent with its week; the reviewer may open it. */
	READABLE,
	/** The viewer mentored the session: nobody reviews their own reports. */
	OWN_REPORT
}
