package com.dps.teknokent.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * The token in a mail's unsubscribe link: the account id and an HMAC of it, so it works without signing in and
 * cannot be made up for someone else. It never expires, since an old mail's link should still work, and it only ever
 * turns e-mail off, which the person can turn back on in their settings.
 */
@Slf4j
@Component
public class MailUnsubscribeTokens {

	private static final String HMAC = "HmacSHA256";
	/** Its own key, derived from the secret, so a token signed here is never valid anywhere else. */
	private static final String PURPOSE = "hocam mail unsubscribe v1";
	private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
	private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
	/** A UUID, a dot and 43 characters of signature; anything much longer is not one of ours. */
	private static final int LONGEST = 100;

	private final byte[] key;

	public MailUnsubscribeTokens(@Value("${app.mail.unsubscribe-secret:}") String secret) {
		if (secret.isBlank()) {
			// Only a local run gets here (a server's realtime secret is never blank): links then work until restart.
			log.warn("No unsubscribe secret: unsubscribe links in mail stop working when the application restarts.");
			byte[] random = new byte[32];
			new SecureRandom().nextBytes(random);
			this.key = random;
		} else {
			this.key = hmac(secret.getBytes(StandardCharsets.UTF_8), PURPOSE);
		}
	}

	public String issue(UUID userId) {
		return userId + "." + ENCODER.encodeToString(sign(userId));
	}

	/** The account a token was issued for; empty for anything that is not a token issued here. */
	public Optional<UUID> verify(@Nullable String token) {
		if (token == null || token.length() > LONGEST) {
			return Optional.empty();
		}
		int dot = token.indexOf('.');
		if (dot < 0) {
			return Optional.empty();
		}
		String id = token.substring(0, dot);
		try {
			UUID userId = UUID.fromString(id);
			// UUID.fromString also takes shortened forms; only the one issue() writes counts.
			if (!userId.toString().equals(id.toLowerCase(Locale.ROOT))) {
				return Optional.empty();
			}
			byte[] given = DECODER.decode(token.substring(dot + 1));
			return MessageDigest.isEqual(sign(userId), given) ? Optional.of(userId) : Optional.empty();
		} catch (IllegalArgumentException notAToken) {
			return Optional.empty();
		}
	}

	private byte[] sign(UUID userId) {
		return hmac(key, userId.toString());
	}

	private static byte[] hmac(byte[] key, String payload) {
		try {
			Mac mac = Mac.getInstance(HMAC);
			mac.init(new SecretKeySpec(key, HMAC));
			return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
		} catch (GeneralSecurityException impossible) {
			// Every Java runtime ships HmacSHA256.
			throw new IllegalStateException(impossible);
		}
	}
}
