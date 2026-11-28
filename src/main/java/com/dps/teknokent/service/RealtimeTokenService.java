package com.dps.teknokent.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.dto.responses.RealtimeTokenResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.util.Texts;

@Service
public class RealtimeTokenService {

	private static final String HMAC_ALGORITHM = "HmacSHA256";
	private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
	private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

	/**
	 * {@code organizationId} is null for an account without a team (ODTÜ's students and coordinators): such a token
	 * opens no meeting room. {@code signedInAt} is null for a token issued without one (a frontend from before it was
	 * sent).
	 */
	public record RealtimeIdentity(UUID userId, @Nullable UUID organizationId, @Nullable Instant signedInAt) {
	}

	@Value("${app.realtime.token-secret:}")
	private String tokenSecret;
	@Value("${app.realtime.token-ttl-seconds:60}")
	private long tokenTtlSeconds;

	private final AppUserRepository appUserRepository;

	public RealtimeTokenService(AppUserRepository appUserRepository) {
		this.appUserRepository = appUserRepository;
	}

	/**
	 * A token for {@code userId} in the team they belong to now, never one the request names. The meeting rooms only
	 * ever open for a member of the meeting's team, so an account without a team (ODTÜ's students and coordinators)
	 * gets a token that opens no meeting room; it still reaches the İŞKUR channels, which check the person, not a
	 * team.
	 */
	@Transactional(readOnly = true)
	public RealtimeTokenResponse issueForOwnTeam(UUID userId, @Nullable Instant signedInAt) {
		AppUser user = appUserRepository.findById(userId)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED,
						Texts.forRequest("error.signInRequired")));
		Organization team = user.getOrganization();
		return issue(userId, team == null ? null : team.getId(), signedInAt);
	}

	public RealtimeTokenResponse issue(UUID userId, @Nullable UUID organizationId, @Nullable Instant signedInAt) {
		Instant expiresAt = Instant.now().plusSeconds(tokenTtlSeconds);
		String payload = userId + ":" + (organizationId == null ? "" : organizationId.toString()) + ":"
				+ expiresAt.getEpochSecond()
				+ (signedInAt == null ? "" : ":" + signedInAt.toEpochMilli());
		String token = ENCODER.encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + "." + sign(payload);
		return new RealtimeTokenResponse(token, expiresAt);
	}

	public @Nullable RealtimeIdentity verify(@Nullable String token) {
		if (token == null || token.isBlank()) {
			return null;
		}
		int separator = token.lastIndexOf('.');
		if (separator <= 0) {
			return null;
		}

		String payload;
		try {
			payload = new String(DECODER.decode(token.substring(0, separator)), StandardCharsets.UTF_8);
		} catch (IllegalArgumentException error) {
			return null;
		}

		String signature = token.substring(separator + 1);
		if (!MessageDigest.isEqual(
				sign(payload).getBytes(StandardCharsets.UTF_8),
				signature.getBytes(StandardCharsets.UTF_8))) {
			return null;
		}

		String[] parts = payload.split(":");
		if (parts.length != 3 && parts.length != 4) {
			return null;
		}
		try {
			if (Instant.ofEpochSecond(Long.parseLong(parts[2])).isBefore(Instant.now())) {
				return null;
			}
			Instant signedInAt = parts.length == 4 ? Instant.ofEpochMilli(Long.parseLong(parts[3])) : null;
			UUID organizationId = parts[1].isEmpty() ? null : UUID.fromString(parts[1]);
			return new RealtimeIdentity(UUID.fromString(parts[0]), organizationId, signedInAt);
		} catch (IllegalArgumentException error) {
			return null;
		}
	}

	private String sign(String payload) {
		if (tokenSecret == null || tokenSecret.isBlank()) {
			throw new InvalidRequestException("Realtime token secret is not configured.");
		}
		try {
			Mac mac = Mac.getInstance(HMAC_ALGORITHM);
			mac.init(new SecretKeySpec(tokenSecret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
			return ENCODER.encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
		} catch (java.security.GeneralSecurityException error) {
			throw new IllegalStateException("Realtime token could not be signed.", error);
		}
	}
}
