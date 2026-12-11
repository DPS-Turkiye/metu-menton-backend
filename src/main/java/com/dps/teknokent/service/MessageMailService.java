package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Sends a new-message e-mail that names only the sender and links back to the thread, never leaking the raw message
 * body. Respects account approval, the reader's MESSAGE preference, and the configured {@link MailService} transport.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageMailService {

	/** Once a reader has been mailed for an unread batch, do not mail again until they read or a day passes. */
	static final Duration BATCH_WINDOW = Duration.ofHours(24);
	private static final Pattern CONTROL_OR_SPACE = Pattern.compile("[\\s\\p{Cntrl}]+");

	private final MailService mailService;
	private final NotificationPreferenceService notificationPreferenceService;

	/**
	 * The instant after which an existing message from the same side means the reader was already notified for the
	 * current unread batch.
	 */
	static Instant unreadCutoff(@Nullable Instant readAt, Instant now) {
		Instant floor = now.minus(BATCH_WINDOW);
		return readAt != null && readAt.isAfter(floor) ? readAt : floor;
	}

	/**
	 * Queues a new-message e-mail after the enclosing transaction commits. Failures are logged and swallowed so e-mail
	 * issues never roll back saving the message.
	 */
	public void sendNewMessage(AppUser recipient, @Nullable String senderName, String path) {
		if (!mailService.isConfigured() || recipient.getStatus() != UserAccountStatus.APPROVED) {
			return;
		}
		try {
			if (!notificationPreferenceService.allows(recipient.getId(), NotificationCategory.MESSAGE)) {
				return;
			}
			String sender = sanitizeOneLine(senderName);
			if (sender == null) {
				sender = Texts.get(recipient, "mail.newMessage.unknownSender");
			}
			String recipientName = sanitizeOneLine(recipient.getFullName());
			String subject = Texts.get(recipient, "mail.newMessage.subject", sender);
			String body = Texts.get(recipient, "mail.newMessage.body", recipientName == null ? "" : recipientName,
					sender, mailService.link(safePath(path)));
			mailService.sendAfterCommit(recipient.getEmail(), subject, body);
		} catch (RuntimeException failure) {
			log.warn("New-message email for user {} could not be prepared", recipient.getId(), failure);
		}
	}

	/** Collapses line breaks and control characters so profile names cannot forge mail headers or inject body lines. */
	private static @Nullable String sanitizeOneLine(@Nullable String value) {
		if (value == null) {
			return null;
		}
		return TextUtils.normalizeOptional(CONTROL_OR_SPACE.matcher(value).replaceAll(" "));
	}

	private static String safePath(@Nullable String path) {
		if (path == null || !path.startsWith("/") || path.startsWith("//")) {
			return "/";
		}
		return path;
	}
}
