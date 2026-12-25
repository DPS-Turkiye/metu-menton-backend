package com.dps.teknokent.domain;

/**
 * Where a peer session's meeting report stands for the staff member looking at the session. Only the weekly summary is
 * reviewed, so a sent meeting report opens once its week's summary is sent ({@link #WITH_WEEKLY_SUMMARY} until then).
 */
public enum PeerSessionReportState {
	/** Cancelled, missed, or not started yet, with no sent report: none is expected. */
	NOT_EXPECTED,
	/** No report yet, a draft, or one back with its mentor for changes. */
	NOT_SENT,
	/** Sent, but its week's summary is not: it opens with the summary. */
	WITH_WEEKLY_SUMMARY,
	/**
	 * Sent, but it does not open on this program's page: filed under another program or none, or its week's summary
	 * was sent under another program.
	 */
	OUTSIDE_PROGRAM,
	/** Sent with its week; the reviewer may open it. */
	READABLE,
	/** The viewer mentored the session: nobody reviews their own reports. */
	OWN_REPORT
}
