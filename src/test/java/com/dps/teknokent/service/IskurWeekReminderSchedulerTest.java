package com.dps.teknokent.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import org.junit.jupiter.api.Test;

class IskurWeekReminderSchedulerTest {

	private final IskurWeekReminderService reminders = mock(IskurWeekReminderService.class);
	private final IskurWeekReminderScheduler scheduler = new IskurWeekReminderScheduler(reminders);

	@Test
	void fridaysTickRemindsAboutThisWeek() {
		scheduler.remindThisWeek();

		verify(reminders).remindThisWeek();
		verifyNoMoreInteractions(reminders);
	}

	@Test
	void mondaysTickRemindsAboutLastWeek() {
		scheduler.remindLastWeek();

		verify(reminders).remindLastWeek();
		verifyNoMoreInteractions(reminders);
	}

	@Test
	void theDailyTickNudgesTheReviewers() {
		scheduler.nudgeReviewers();

		verify(reminders).nudgeReviewers();
		verifyNoMoreInteractions(reminders);
	}
}
