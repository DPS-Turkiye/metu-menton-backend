package com.dps.teknokent.service;

import java.text.Normalizer;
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
	 * passes. Coordinator chats advance the read mark on open; on Hocam desktop mentorship requests advance it only
	 * when the recipient replies (and on {@code /read} where called), so request threads effectively send at most one
	 * e-mail per 24 hours until the recipient replies. İŞKUR channels do not use this window at all: they follow
	 * {@link IskurChannelNotifier}'s own rule, one notification until the person opens the channel, with no daily
	 * re-opening.
	 */
	static final Duration BATCH_WINDOW = Duration.ofHours(24);
	static final int MAX_NAME_LENGTH = 60;
	private static final Pattern FORMAT_CHARS = Pattern.compile("\\p{Cf}+");
	/** White space of every kind: also NEL, the line and paragraph separators and the no-break spaces. */
	private static final Pattern CONTROL_OR_SPACE = Pattern.compile("[\\s\\p{Cc}\\p{Z}]+");
	private static final String WORD_CHAR = "[\\p{L}\\p{N}]";
	/**
	 * Text a mail client could turn into a link: an address or path ({@code @}, {@code /}), a {@code www.} host, an IP
	 * address, or a bare host. A bare host ends in any two-letter ending (country codes) or a common longer one; "dr"
	 * is left out so "Prof.Dr." stays a name. Matched after NFKC, so full-width dots count as dots.
	 */
	private static final Pattern LINK_LIKE = Pattern.compile("[@/]|www[.。]|\\d{1,3}(?:[.。]\\d{1,3}){3}"
			+ "|(?<!" + WORD_CHAR + ")" + WORD_CHAR + "(?:" + WORD_CHAR + "|-)*[.。]"
			+ "(?:(?!dr(?!" + WORD_CHAR + "))[a-z]{2}|com|net|org|edu|gov|mil|int|info|biz|name|pro|xyz|app|dev|link"
			+ "|live|shop|store|site|online|click|top|tech|club|blog|page|web|cloud|icu|vip|work|zip|mov|invalid)"
			+ "(?!" + WORD_CHAR + ")",
			Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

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
	 * A display name is free text, so before it goes into a system e-mail it is normalised (NFKC), stripped of
	 * bidi/format characters, collapsed to one line, clipped to {@link #MAX_NAME_LENGTH}, and dropped when it looks
	 * like a link, so it can neither forge headers nor carry a phishing address.
	 */
	private static @Nullable String sanitizeSenderName(@Nullable String value) {
		String cleaned = cleanOneLine(value);
		if (cleaned == null || LINK_LIKE.matcher(cleaned).find()) {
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
		String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC);
		String withoutFormat = FORMAT_CHARS.matcher(normalized).replaceAll("");
		return TextUtils.normalizeOptional(CONTROL_OR_SPACE.matcher(withoutFormat).replaceAll(" "));
	}

	private static String safePath(@Nullable String path) {
		if (path == null || !path.startsWith("/") || path.startsWith("//")) {
			return "/";
		}
		return path;
	}
}
