package com.dps.teknokent.service;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.dps.teknokent.util.EmailDomains;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class MailService {

	private static final Pattern CONTROL_OR_SPACE = Pattern.compile("[\\s\\p{Cntrl}]+");

	private final MailTransport transport;
	private final String fromAddress;
	private final String publicUrl;
	private final Executor afterCommitExecutor;
	private final List<String> skippedDomains;

	public MailService(
			MailTransport transport,
			@Value("${app.mail.from:}") String fromAddress,
			@Value("${app.mail.public-url:https://menton.com.tr}") String publicUrl,
			@Qualifier("mailExecutor") Executor afterCommitExecutor,
			@Value("${app.mail.skip-domains:}") List<String> skippedDomains) {
		this.transport = transport;
		this.afterCommitExecutor = afterCommitExecutor;
		this.skippedDomains = skippedDomains.stream().map(EmailDomains::normalizeEmail)
				.filter(domain -> !domain.isEmpty()).toList();
		this.fromAddress = fromAddress.trim();
		this.publicUrl = publicUrl.trim().replaceAll("/+$", "");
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

	/** Sends right away and says whether the mail was accepted; a bounce reported later is not seen here. */
	public boolean sendNow(String to, String subject, String body) {
		return isConfigured() && to != null && !to.isBlank() && send(to, subject, body);
	}

	public void sendAfterCommit(String to, String subject, String body) {
		if (!isConfigured() || to == null || to.isBlank()) {
			return;
		}
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			send(to, subject, body);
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
							send(to, subject, body);
						} catch (RuntimeException error) {
							log.warn("Email to {} failed: {}", to, error.getMessage());
						}
					});
				} catch (RejectedExecutionException shuttingDown) {
					// Only while shutting down; this inline send does hold the connection.
					send(to, subject, body);
				}
			}
		});
	}

	private boolean skipped(String to) {
		return skippedDomains.contains(EmailDomains.domainOf(to));
	}

	private boolean send(String to, String subject, String body) {
		if (skipped(to)) {
			// Counts as done, so nobody tries it again.
			log.info("Email to a skipped domain ({}) not sent", EmailDomains.domainOf(to));
			return true;
		}
		String safeSubject = CONTROL_OR_SPACE.matcher(subject).replaceAll(" ").trim();
		return transport.send(fromAddress, to, safeSubject, body);
	}
}
