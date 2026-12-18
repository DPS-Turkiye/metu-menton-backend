package com.dps.teknokent.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
 * the configured number of days ({@link IskurWeekReminderSettings}). Each is a bell (and push) plus an e-mail. Nothing
 * new is stored:
 * the notifications already sent are the record, so a second run on the same day, or a second instance, tells no one
 * twice.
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

	/** Friday: about this week. Answers how many interns were reminded. */
	@Transactional
	public int remindThisWeek() {
		return remindToSend(calendar.weekStartOf(calendar.today()));
	}

	/** Monday: about the week just over, to the ones who still have not sent it. */
	@Transactional
	public int remindLastWeek() {
		return remindToSend(calendar.weekStartOf(calendar.today()).minusDays(7));
	}

	/** Every day: one nudge per sent week that has waited too long, to whoever reviews it now. */
	@Transactional
	public int nudgeReviewers() {
		Instant now = calendar.now();
		int nudged = 0;
		for (Program program : runningPrograms()) {
			IskurWeekTrackingService.Snapshot snapshot = tracking.snapshot(program.getId());
			for (IskurWorkWeek week : tracking.waitingLong(snapshot, now)) {
				nudged += nudge(program, snapshot, week, now);
			}
		}
		if (nudged > 0) {
			log.info("İŞKUR weekly log: {} reviewer nudges sent", nudged);
		}
		return nudged;
	}

	private int remindToSend(LocalDate monday) {
		// Since the start of today in Turkey: Friday's note does not stop Monday's about the same week.
		Instant since = calendar.today().atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
		String href = "/student/work-log?view=weekly&week=" + monday;
		int reminded = 0;
		for (Program program : runningPrograms()) {
			IskurWeekTrackingService.Snapshot snapshot = tracking.snapshot(program.getId());
			Map<UUID, AppUser> people = snapshot.people();
			for (IskurPlacement placement : tracking.notSent(snapshot, monday)) {
				AppUser intern = people.get(placement.getUserId());
				if (intern == null
						|| notificationRepository.existsByRecipientIdAndHrefAndCreatedAtAfter(intern.getId(), href,
								since)) {
					continue;
				}
				String week = monday.format(DAY);
				notifications.create(intern, NotificationCategory.GENERAL,
						Texts.get(intern, "notification.iskurWeekReminder.title"),
						Texts.get(intern, "notification.iskurWeekReminder.body", week), href);
				mail(intern, "mail.iskurWeekReminder", href, week);
				reminded++;
			}
		}
		if (reminded > 0) {
			log.info("İŞKUR weekly log: {} interns reminded to send the week of {}", reminded, monday);
		}
		return reminded;
	}

	private int nudge(Program program, IskurWeekTrackingService.Snapshot snapshot, IskurWorkWeek week, Instant now) {
		IskurPlacement placement = snapshot.placementOf(week.getUserId());
		AppUser intern = snapshot.people().get(week.getUserId());
		Instant submittedAt = week.getSubmittedAt();
		if (placement == null || intern == null || submittedAt == null) {
			return 0;
		}
		Set<UUID> reviewers = snapshot.reviewersOf(placement);
		String href = "/student/team/weeks/" + week.getId();
		if (reviewers.isEmpty()) {
			reviewers = workWeeks.fallbackReviewers(placement);
			href = "/coordinator/programs/" + program.getId() + "/iskur/weeks/" + week.getId();
		}
		String link = href + NUDGE_MARK;
		String days = Integer.toString(IskurWeekTrackingService.waitedDays(submittedAt, now));
		int sent = 0;
		for (AppUser reviewer : users.findAllById(reviewers)) {
			// Once per sending: a resend moves submittedAt, so the next wait gets its own nudge.
			if (notificationRepository.existsByRecipientIdAndHrefAndCreatedAtAfter(reviewer.getId(), link,
					submittedAt)) {
				continue;
			}
			notifications.create(reviewer, NotificationCategory.GENERAL,
					Texts.get(reviewer, "notification.iskurWeekWaiting.title"),
					Texts.get(reviewer, "notification.iskurWeekWaiting.body", intern.getFullName(), days), link);
			// The mail leaves the intern's name out: a display name is free text, and the link says the rest.
			mail(reviewer, "mail.iskurWeekWaiting", link, days);
			sent++;
		}
		return sent;
	}

	private void mail(AppUser recipient, String key, String href, String detail) {
		if (recipient.getStatus() != UserAccountStatus.APPROVED || !mailService.reaches(recipient.getEmail())) {
			return;
		}
		try {
			mailService.sendAfterCommit(recipient.getEmail(), Texts.get(recipient, key + ".subject"),
					Texts.get(recipient, key + ".body", detail, mailService.link(href)));
		} catch (RuntimeException failure) {
			log.warn("İŞKUR weekly-log mail for user {} could not be prepared", recipient.getId(), failure);
		}
	}

	/**
	 * Running İŞKUR programs, each locked for the rest of the transaction: a second instance running the same job
	 * waits here, then finds the notifications this one wrote.
	 */
	private List<Program> runningPrograms() {
		List<Program> running = programs.findWithFeature(ProgramFeature.ISKUR).stream()
				.filter(program -> program.getStatus() == ProgramStatus.ACTIVE)
				.toList();
		running.forEach(program -> programs.findByIdForUpdate(program.getId()));
		return running;
	}
}
