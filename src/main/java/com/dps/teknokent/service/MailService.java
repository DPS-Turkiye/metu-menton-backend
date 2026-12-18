package com.dps.teknokent.service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.OutgoingMail;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.util.EmailDomains;
import com.dps.teknokent.util.Texts;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import lombok.extern.slf4j.Slf4j;

/**
 * Every e-mail goes out through here. Account mails (sign-up, password, invitations) always go. Every other mail is
 * optional: it follows the person's notification preferences, and it carries an unsubscribe link and the one-click
 * unsubscribe headers of RFC 8058.
 */
@Slf4j
@Service
public class MailService {

	static final String LIST_UNSUBSCRIBE = "List-Unsubscribe";
	static final String LIST_UNSUBSCRIBE_POST = "List-Unsubscribe-Post";
	static final String ONE_CLICK = "List-Unsubscribe=One-Click";
	/** The web page a person opens from the footer; opening it changes nothing until they press its button. */
	static final String UNSUBSCRIBE_PAGE = "/unsubscribe?token=";
	/** Where a mail client posts the one-click request; the site passes it on to the API. */
	static final String UNSUBSCRIBE_POST = "/api/email-center/unsubscribe?token=";

	private static final Pattern CONTROL_OR_SPACE = Pattern.compile("[\\s\\p{Cntrl}]+");

	private final MailTransport transport;
	private final String fromAddress;
	private final String fromName;
	private final @Nullable String replyTo;
	private final String publicUrl;
	private final Executor afterCommitExecutor;
	private final List<String> skippedDomains;
	private final NotificationPreferenceService preferences;
	private final MailUnsubscribeTokens unsubscribeTokens;

	public MailService(
			MailTransport transport,
			@Value("${app.mail.from:}") String fromAddress,
			@Value("${app.mail.from-name:}") String fromName,
			@Value("${app.mail.reply-to:}") String replyTo,
			@Value("${app.mail.public-url:https://menton.com.tr}") String publicUrl,
			@Qualifier("mailExecutor") Executor afterCommitExecutor,
			@Value("${app.mail.skip-domains:}") List<String> skippedDomains,
			NotificationPreferenceService preferences,
			MailUnsubscribeTokens unsubscribeTokens) {
		this.transport = transport;
		this.afterCommitExecutor = afterCommitExecutor;
		this.skippedDomains = skippedDomains.stream().map(EmailDomains::normalizeEmail)
				.filter(domain -> !domain.isEmpty()).toList();
		this.fromAddress = fromAddress.trim();
		this.fromName = CONTROL_OR_SPACE.matcher(fromName).replaceAll(" ").trim();
		this.replyTo = replyToAddress(replyTo.trim());
		this.publicUrl = publicUrl.trim().replaceAll("/+$", "");
		this.preferences = preferences;
		this.unsubscribeTokens = unsubscribeTokens;
	}

	public String link(String path) {
		return publicUrl + path;
	}

	public boolean isConfigured() {
		return transport.readyWith(fromAddress);
	}

	/**
	 * Whether mail to this address can go out at all. A test account's made-up address takes none: it would bounce,
	 * and bounces count against the sender's reputation.
	 */
	public boolean reaches(String to) {
		return isConfigured() && to != null && !to.isBlank() && !skipped(to);
	}

	/** Whether this person wants optional mail of this kind: their e-mail switch and the kind's own switch. */
	public boolean wanted(AppUser recipient, NotificationCategory category) {
		return preferences.allowsEmail(recipient.getId(), category);
	}

	/** An account mail, sent right away; says whether it was accepted. A bounce reported later is not seen here. */
	public boolean sendNow(String to, String subject, String body) {
		return isConfigured() && to != null && !to.isBlank() && send(plain(to, subject, body));
	}

	/** An account mail, sent once the caller's transaction commits. */
	public void sendAfterCommit(String to, String subject, String body) {
		if (!isConfigured() || to == null || to.isBlank()) {
			return;
		}
		afterCommit(plain(to, subject, body));
	}

	/**
	 * An optional mail, sent right away when the person wants it. True when it went or was not wanted, so a caller
	 * that retries failures does not retry one the person turned off.
	 */
	public boolean sendOptionalNow(AppUser recipient, NotificationCategory category, String subject, String body) {
		if (!isConfigured()) {
			return false;
		}
		// An account without an address can never be mailed, so trying again would only wait out the retries.
		if (recipient.getEmail() == null || recipient.getEmail().isBlank()) {
			return true;
		}
		return !wanted(recipient, category) || send(optional(recipient, subject, body));
	}

	/** An optional mail, sent once the caller's transaction commits, when the person wants it. */
	public void sendOptionalAfterCommit(AppUser recipient, NotificationCategory category, String subject,
			String body) {
		if (!isConfigured() || recipient.getEmail() == null || recipient.getEmail().isBlank()
				|| !wanted(recipient, category)) {
			return;
		}
		afterCommit(optional(recipient, subject, body));
	}

	private void afterCommit(OutgoingMail mail) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			send(mail);
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				// afterCommit runs before the transaction hands its connection back, so sending here would hold
				// that connection for the whole round trip to the mail server.
				try {
					afterCommitExecutor.execute(() -> {
						try {
							send(mail);
						} catch (RuntimeException error) {
							log.warn("Email to an address at {} failed: {}", EmailDomains.domainOf(mail.to()),
									error.getMessage());
						}
					});
				} catch (RejectedExecutionException shuttingDown) {
					// Only while shutting down; this inline send does hold the connection.
					send(mail);
				}
			}
		});
	}

	private OutgoingMail plain(String to, String subject, String body) {
		return new OutgoingMail(fromAddress, fromName, replyTo, to, subject, body, Map.of());
	}

	/** The footer's link opens a page with a button; the header's is for the mail client's own button. */
	private OutgoingMail optional(AppUser recipient, String subject, String body) {
		String token = unsubscribeTokens.issue(recipient.getId());
		String footer = Texts.get(recipient, "mail.footer.optional", link(UNSUBSCRIBE_PAGE + token));
		Map<String, String> headers = Map.of(
				LIST_UNSUBSCRIBE, "<" + link(UNSUBSCRIBE_POST + token) + ">",
				LIST_UNSUBSCRIBE_POST, ONE_CLICK);
		return new OutgoingMail(fromAddress, fromName, replyTo, recipient.getEmail(), subject,
				body + "\n\n" + footer, headers);
	}

	private boolean skipped(String to) {
		return skippedDomains.contains(EmailDomains.domainOf(to));
	}

	private boolean send(OutgoingMail mail) {
		if (skipped(mail.to())) {
			// Counts as done, so nobody tries it again.
			log.info("Email to a skipped domain ({}) not sent", EmailDomains.domainOf(mail.to()));
			return true;
		}
		String safeSubject = CONTROL_OR_SPACE.matcher(mail.subject()).replaceAll(" ").trim();
		return transport.send(new OutgoingMail(mail.fromAddress(), mail.fromName(), mail.replyTo(), mail.to(),
				safeSubject, mail.body(), mail.headers()));
	}

	/** A Reply-To the mail server would refuse would fail every mail, so a bad one stops the start-up instead. */
	private static @Nullable String replyToAddress(String value) {
		if (value.isEmpty()) {
			return null;
		}
		try {
			new InternetAddress(value, true).validate();
			return value;
		} catch (AddressException invalid) {
			throw new IllegalStateException("MAIL_REPLY_TO is not a valid e-mail address.", invalid);
		}
	}
}
