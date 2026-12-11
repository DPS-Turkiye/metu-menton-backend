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

	/**
	 * Once a reader has been mailed for an unread batch, do not mail again until their read mark advances or a day
	 * passes. Coordinator chats and İŞKUR channels advance the read mark on open; on Hocam desktop mentorship
	 * requests advance it when the recipient replies (and on {@code /read} where called), so request threads
	 * effectively send at most one e-mail per 24 hours until the recipient replies.
	 */
	static final Duration BATCH_WINDOW = Duration.ofHours(24);
	static final int MAX_NAME_LENGTH = 60;
	private static final Pattern FORMAT_CHARS = Pattern.compile("\\p{Cf}+");
	private static final Pattern CONTROL_OR_SPACE = Pattern.compile("[\\s\\p{Cntrl}]+");
	/** A scheme, a {@code www.} host, or a bare host a mail client would turn into a link. */
	private static final Pattern URL_LIKE = Pattern.compile("(?i)(https?://|\\bwww\\."
			+ "|\\b[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\\.(?:[a-z]{2,}/"
			+ "|(?:com|net|org|edu|gov|io|co|me|tr|xyz|app|dev|link|ly|gg|info|biz|site|online|click|top|invalid)"
			+ "(?:\\b|/|\\?|#|:)))");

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
			String sender = sanitizeSenderName(senderName);
			if (sender == null) {
				sender = Texts.get(recipient, "mail.newMessage.unknownSender");
			}
			String recipientName = sanitizeName(recipient.getFullName());
			String subject = Texts.get(recipient, "mail.newMessage.subject", sender);
			String body = Texts.get(recipient, "mail.newMessage.body", recipientName == null ? "" : recipientName,
					sender, mailService.link(safePath(path)));
			mailService.sendAfterCommit(recipient.getEmail(), subject, body);
		} catch (RuntimeException failure) {
			log.warn("New-message email for user {} could not be prepared", recipient.getId(), failure);
		}
	}

	/**
	 * Strips bidi/format chars, collapses line breaks and control chars, rejects URL-like phishing text, and clips to
	 * {@link #MAX_NAME_LENGTH} so a display name cannot forge headers or craft phishing links in system e-mails.
	 */
	private static @Nullable String sanitizeSenderName(@Nullable String value) {
		String cleaned = cleanOneLine(value);
		if (cleaned == null || URL_LIKE.matcher(cleaned).find()) {
			return null;
		}
		return TextUtils.clip(cleaned, MAX_NAME_LENGTH);
	}

	private static @Nullable String sanitizeName(@Nullable String value) {
		String cleaned = cleanOneLine(value);
		return cleaned == null ? null : TextUtils.clip(cleaned, MAX_NAME_LENGTH);
	}

	private static @Nullable String cleanOneLine(@Nullable String value) {
		if (value == null) {
			return null;
		}
		String withoutFormat = FORMAT_CHARS.matcher(value).replaceAll("");
		return TextUtils.normalizeOptional(CONTROL_OR_SPACE.matcher(withoutFormat).replaceAll(" "));
	}

	private static String safePath(@Nullable String path) {
		if (path == null || !path.startsWith("/") || path.startsWith("//")) {
			return "/";
		}
		return path;
	}
}
