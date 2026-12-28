package com.dps.teknokent.domain;

/**
 * How a program's team members send their work log. {@link #WEEKLY}: the week, decided once. {@link #DAILY}: each day
 * with logged work, decided day by day, and no week. {@link #BOTH}: each day for the leader to read, and the week
 * decided once.
 */
public enum IskurReportFrequency {
	WEEKLY,
	DAILY,
	BOTH;

	public boolean sendsDays() {
		return this != WEEKLY;
	}
}
