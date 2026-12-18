package com.dps.teknokent.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/**
 * The weekly-log reminders, in Turkish time: Friday afternoon about this week, Monday morning about last week, and a
 * daily look for sent weeks that have waited too long.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.iskur.week-reminders", name = "enabled", havingValue = "true", matchIfMissing = true)
public class IskurWeekReminderScheduler {

	private final IskurWeekReminderService reminders;

	@Scheduled(cron = "${app.iskur.week-reminders.this-week-cron:0 0 16 * * FRI}", zone = "Europe/Istanbul")
	public void remindThisWeek() {
		reminders.remindThisWeek();
	}

	@Scheduled(cron = "${app.iskur.week-reminders.last-week-cron:0 0 10 * * MON}", zone = "Europe/Istanbul")
	public void remindLastWeek() {
		reminders.remindLastWeek();
	}

	@Scheduled(cron = "${app.iskur.week-reminders.nudge-cron:0 30 9 * * *}", zone = "Europe/Istanbul")
	public void nudgeReviewers() {
		reminders.nudgeReviewers();
	}
}
