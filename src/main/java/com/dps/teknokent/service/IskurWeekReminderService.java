package com.dps.teknokent.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToIntFunction;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.dps.teknokent.domain.IskurReportFrequency;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurWorkWeek;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.NotificationRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The weekly-log reminders (18 Dec): a "send your week" note to the interns who have not sent it (on Friday about
 * this week, on Monday again about last week), and one nudge to the reviewer of a week that has waited
 * the configured number of days ({@link IskurWeekReminderSettings}). In a "daily" program the same two reminders name
 * the
 * days with logged work that were not sent (Arya, 28 Dec), and the nudge is about the longest waiting day. Each is a
 * bell (and push) plus an e-mail. Nothing
 * new is stored: the notifications already sent are the record, so a second run on the same day, or a second instance,
 * tells no one twice. Each program runs in its own short transaction, so one program's failure does not stop the
 * others; only approved accounts are told.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IskurWeekReminderService {

	/** Added to a nudge's link, so the guard tells it apart from the notification sent with the week. */
	static final String NUDGE_MARK = "?from=reminder";
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT);

	private final ProgramRepository programs;
	private final IskurWeekTrackingService tracking;
	private final IskurWorkWeekService workWeeks;
	private final AppUserRepository users;
	private final NotificationRepository notificationRepository;
	private final NotificationService notifications;
	private final MailService mailService;
	private final PeerReportCalendar calendar;
	private final PlatformTransactionManager transactionManager;

	/** Friday: about this week. Answers how many interns were reminded. */
	public int remindThisWeek() {
		return remindToSend(calendar.weekStartOf(calendar.today()));
	}

	/** Monday: about the week just over, to the ones who still have not sent it. */
	public int remindLastWeek() {
		return remindToSend(calendar.weekStartOf(calendar.today()).minusDays(7));
	}

	/** Every day: one nudge per week with something that has waited too long, to whoever reviews it now. */
	public int nudgeReviewers() {
		Instant now = calendar.now();
		int nudged = eachRunningProgram("reviewer nudge", program -> {
			IskurWeekTrackingService.Snapshot snapshot = tracking.snapshot(program.getId());
			int sent = 0;
			for (IskurWeekTrackingService.Waiting waiting : tracking.waitingLong(snapshot, now)) {
				sent += nudge(program, snapshot, waiting, now);
			}
			return sent;
		});
		if (nudged > 0) {
			log.info("İŞKUR weekly log: {} reviewer nudges sent", nudged);
		}
		return nudged;
	}

	private int remindToSend(LocalDate monday) {
		// Since the start of today in Turkey: Friday's note does not stop Monday's about the same week.
		Instant since = calendar.today().atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
		String href = "/student/work-log?view=weekly&week=" + monday;
		String week = monday.format(DAY);
		int reminded = eachRunningProgram("send reminder", program -> {
			if (program.getEndDate() != null && program.getEndDate().isBefore(monday)) {
				return 0;
			}
			IskurWeekTrackingService.Snapshot snapshot = tracking.snapshot(program.getId());
			if (snapshot.timeline().on(monday) == IskurReportFrequency.DAILY) {
				return remindOfDays(program, snapshot, monday, since);
			}
			Map<UUID, AppUser> people = snapshot.people();
			int sent = 0;
			for (IskurPlacement placement : tracking.notSent(snapshot, monday)) {
				AppUser intern = people.get(placement.getUserId());
				if (intern == null || !remindable(intern, href, since)) {
					continue;
				}
				notifications.create(intern, NotificationCategory.GENERAL,
						Texts.get(intern, "notification.iskurWeekReminder.title"),
						Texts.get(intern, "notification.iskurWeekReminder.body", week), href);
				mail(intern, "mail.iskurWeekReminder", href, week);
				sent++;
			}
			return sent;
		});
		if (reminded > 0) {
			log.info("İŞKUR weekly log: {} interns reminded to send the week of {}", reminded, monday);
		}
		return reminded;
	}

	private boolean remindable(AppUser intern, String href, Instant since) {
		return intern.getStatus() == UserAccountStatus.APPROVED && !notificationRepository
				.existsByRecipientIdAndHrefAndCreatedAtAfter(intern.getId(), href, since);
	}

	private int remindOfDays(Program program, IskurWeekTrackingService.Snapshot snapshot, LocalDate monday,
			Instant since) {
		// Marked, so a decision on a day (the same link) does not pass for today's reminder.
		String href = "/student/work-log?view=daily&week=" + monday + "&from=reminder";
		int sent = 0;
		for (IskurPlacement placement : snapshot.placed()) {
			AppUser intern = snapshot.people().get(placement.getUserId());
			if (intern == null || !tracking.expected(placement, monday) || !remindable(intern, href, since)) {
				continue;
			}
			List<LocalDate> missed = workWeeks.missedDays(intern, program.getId(), monday);
			if (missed.isEmpty()) {
				continue;
			}
			String days = IskurWorkWeekService.dayList(missed);
			notifications.create(intern, NotificationCategory.GENERAL,
					Texts.get(intern, "notification.iskurDayReminder.title"),
					Texts.get(intern, "notification.iskurDayReminder.body", days), href);
			mail(intern, "mail.iskurDayReminder", href, days);
			sent++;
		}
		return sent;
	}

	private int nudge(Program program, IskurWeekTrackingService.Snapshot snapshot,
			IskurWeekTrackingService.Waiting waiting, Instant now) {
		IskurWorkWeek week = waiting.week();
		IskurPlacement placement = snapshot.placementOf(week.getUserId());
		AppUser intern = snapshot.people().get(week.getUserId());
		Instant submittedAt = waiting.since();
		if (placement == null || intern == null) {
			return 0;
		}
		Set<UUID> reviewers = snapshot.reviewersOf(placement);
		String href = "/student/team/weeks/" + week.getId();
		if (reviewers.isEmpty()) {
			reviewers = workWeeks.fallbackReviewers(placement);
			href = "/coordinator/programs/" + program.getId() + "/iskur/weeks/" + week.getId();
		}
		// Per day in a "daily" program: once the longest waiting day is decided, the next one gets its own nudge.
		String link = href + NUDGE_MARK + (waiting.day() == null ? "" : "&day=" + waiting.day());
		String days = Integer.toString(IskurWeekTrackingService.waitedDays(submittedAt, now));
		String key = waiting.day() == null ? "iskurWeekWaiting" : "iskurDayWaiting";
		int sent = 0;
		for (AppUser reviewer : users.findAllById(reviewers)) {
			// Once per sending: a resend moves submittedAt, so the next wait gets its own nudge.
			if (reviewer.getStatus() != UserAccountStatus.APPROVED
					|| notificationRepository.existsByRecipientIdAndHrefAndCreatedAtAfter(reviewer.getId(), link,
							submittedAt)) {
				continue;
			}
			notifications.create(reviewer, NotificationCategory.GENERAL,
					Texts.get(reviewer, "notification." + key + ".title"),
					Texts.get(reviewer, "notification." + key + ".body", intern.getFullName(), days), link);
			// The mail leaves the intern's name out: a display name is free text, and the link says the rest.
			mail(reviewer, "mail." + key, link, days);
			sent++;
		}
		return sent;
	}

	private void mail(AppUser recipient, String key, String href, String detail) {
		if (!mailService.reaches(recipient.getEmail())) {
			return;
		}
		try {
			// A reminder, not an account mail: it follows the e-mail switch and carries the unsubscribe link.
			mailService.sendOptionalAfterCommit(recipient, NotificationCategory.GENERAL,
					Texts.get(recipient, key + ".subject"),
					Texts.get(recipient, key + ".body", detail, mailService.link(href)));
		} catch (RuntimeException failure) {
			log.warn("İŞKUR weekly-log mail for user {} could not be prepared", recipient.getId(), failure);
		}
	}

	/**
	 * Runs the work for each running İŞKUR program, in id order, each in its own transaction with the program locked:
	 * a second instance running the same job waits on the lock, then finds the notifications this one wrote. A failure
	 * is logged and skips only that program. Answers the total the work counted.
	 */
	private int eachRunningProgram(String job, ToIntFunction<Program> work) {
		List<UUID> ids = programs.findWithFeature(ProgramFeature.ISKUR).stream()
				.filter(program -> program.getStatus() == ProgramStatus.ACTIVE)
				.map(Program::getId)
				.sorted()
				.toList();
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		int total = 0;
		for (UUID id : ids) {
			try {
				Integer done = transaction.execute(status -> programs.findByIdForUpdate(id)
						.filter(program -> program.getStatus() == ProgramStatus.ACTIVE)
						.map(work::applyAsInt)
						.orElse(0));
				total += done == null ? 0 : done;
			} catch (RuntimeException failure) {
				log.warn("İŞKUR weekly log: {} failed for program {}", job, id, failure);
			}
		}
		return total;
	}
}
