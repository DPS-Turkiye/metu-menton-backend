package com.dps.teknokent.domain;

import java.util.Map;

import org.jspecify.annotations.Nullable;

/**
 * One plain-text e-mail as a transport sends it: the sender's address and display name, where replies go (none means
 * the sender), one recipient, and any extra headers, such as the one-click unsubscribe pair of RFC 8058.
 */
public record OutgoingMail(
		String fromAddress,
		String fromName,
		@Nullable String replyTo,
		String to,
		String subject,
		String body,
		Map<String, String> headers) {

	public OutgoingMail {
		headers = Map.copyOf(headers);
	}

	/** A mail with no display name, no Reply-To and no extra headers. */
	public static OutgoingMail plain(String fromAddress, String to, String subject, String body) {
		return new OutgoingMail(fromAddress, "", null, to, subject, body, Map.of());
	}
}
