package com.dps.teknokent.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * How long a sent week may wait for its reviewer before it counts as late on the coordinators' screens and its
 * reviewer is nudged ({@code app.iskur.week-reminders.wait-days}, three days by default).
 */
@Component
public class IskurWeekReminderSettings {

	private final int waitDays;

	public IskurWeekReminderSettings(@Value("${app.iskur.week-reminders.wait-days:3}") int waitDays) {
		this.waitDays = Math.max(1, waitDays);
	}

	public int waitDays() {
		return waitDays;
	}
}
