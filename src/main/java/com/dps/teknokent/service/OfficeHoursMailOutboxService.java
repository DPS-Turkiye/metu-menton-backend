package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.OfficeHoursMailOutbox;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.OfficeHoursMailOutboxRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Office-hours e-mails (FR-OH-17) and the İŞKUR team announcements go through a table instead of straight to the mail
 * server, so a send that fails is tried again rather than lost. A mail is queued in the same transaction as the change
 * it reports, so a change that rolls
 * back sends nothing; the scheduler then sends what is due, at most a minute later.
 */
@Slf4j
@Service
public class OfficeHoursMailOutboxService {

	/** One send and five retries, about four and a half hours in all, then the mail is dropped. */
	static final int MAX_ATTEMPTS = 6;
	/** The wait after the first, second, … failed attempt. */
	static final List<Duration> BACKOFF = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5),
			Duration.ofMinutes(15), Duration.ofHours(1), Duration.ofHours(3));
	/** Long enough for any SES call; a server that dies mid-send leaves the mail to be tried again after it. */
	static final Duration LEASE = Duration.ofMinutes(5);

	private final OfficeHoursMailOutboxRepository outboxRepository;
	private final MailService mailService;
	private final AppUserRepository appUserRepository;
	private final ApplicationEventPublisher events;
	private final Clock clock;

	@Autowired
	public OfficeHoursMailOutboxService(OfficeHoursMailOutboxRepository outboxRepository, MailService mailService,
			AppUserRepository appUserRepository, ApplicationEventPublisher events) {
		this(outboxRepository, mailService, appUserRepository, events, Clock.systemUTC());
	}

	OfficeHoursMailOutboxService(OfficeHoursMailOutboxRepository outboxRepository, MailService mailService,
			AppUserRepository appUserRepository, ApplicationEventPublisher events, Clock clock) {
		this.outboxRepository = outboxRepository;
		this.mailService = mailService;
		this.appUserRepository = appUserRepository;
		this.events = events;
		this.clock = clock;
	}

	/**
	 * Queues a mail in the caller's transaction and answers its id; null and nothing queued when mail is switched off
	 * or the address is one mail never goes to, as nothing could send it.
	 */
	public @Nullable UUID enqueue(String to, String subject, String body) {
		if (!mailService.reaches(to)) {
			return null;
		}
		return save(to, subject, body, null, null);
	}

	/**
	 * Queues a mail that can be turned off, for an account; null and nothing queued when the person does not want it.
	 * Their preferences are asked again when it is sent, and it then carries their unsubscribe link.
	 */
	public @Nullable UUID enqueueOptional(AppUser recipient, NotificationCategory category, String subject,
			String body) {
		if (!mailService.reaches(recipient.getEmail()) || !mailService.wanted(recipient, category)) {
			return null;
		}
		return save(recipient.getEmail(), subject, body, recipient.getId(), category);
	}

	private UUID save(String to, String subject, String body, @Nullable UUID recipientId,
			@Nullable NotificationCategory category) {
		Instant now = clock.instant();
		OfficeHoursMailOutbox mail = new OfficeHoursMailOutbox();
		mail.setId(UUID.randomUUID());
		mail.setToAddress(to);
		mail.setSubject(subject);
		mail.setBody(body);
		mail.setRecipientId(recipientId);
		mail.setCategory(category);
		mail.setNextAttemptAt(now);
		mail.setCreatedAt(now);
		outboxRepository.save(mail);
		return mail.getId();
	}

	/** Takes a mail back before it goes; false when it has already been sent or given up on. */
	public boolean cancel(UUID mailId) {
		return outboxRepository.remove(mailId) == 1;
	}

	/**
	 * Sends the mails that are due. Each is claimed first, so two servers never both send it; a sent one is deleted, a
	 * failed one waits its back-off, and one that failed {@link #MAX_ATTEMPTS} times is dropped. Returns how many went.
	 */
	public int deliverDue(Instant now) {
		int sent = 0;
		for (OfficeHoursMailOutbox mail : outboxRepository
				.findTop50ByNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(now)) {
			if (outboxRepository.claim(mail.getId(), mail.getNextAttemptAt(), now.plus(LEASE)) != 1) {
				continue;
			}
			int attempt = mail.getAttempts() + 1;
			if (deliver(mail)) {
				outboxRepository.remove(mail.getId());
				sent++;
				continue;
			}
			if (attempt >= MAX_ATTEMPTS) {
				// The address stays out of the log; the id is enough to find what it belongs to.
				log.warn("Mail {} dropped after {} failed attempts", mail.getId(), attempt);
				events.publishEvent(new MailDroppedEvent(mail.getId()));
				outboxRepository.remove(mail.getId());
				continue;
			}
			outboxRepository.retryAt(mail.getId(), now.plus(BACKOFF.get(attempt - 1)));
		}
		return sent;
	}

	/**
	 * Sends one queued mail; true when it went or no longer should. A mail that can be turned off goes to the account's
	 * current address and only if the person still wants it; an account gone since it was queued gets nothing.
	 */
	private boolean deliver(OfficeHoursMailOutbox mail) {
		if (mail.getRecipientId() == null || mail.getCategory() == null) {
			return mailService.sendNow(mail.getToAddress(), mail.getSubject(), mail.getBody());
		}
		AppUser recipient = appUserRepository.findById(mail.getRecipientId())
				.filter(account -> account.getStatus() != UserAccountStatus.DELETED).orElse(null);
		return recipient == null
				|| mailService.sendOptionalNow(recipient, mail.getCategory(), mail.getSubject(), mail.getBody());
	}
}
