package com.dps.teknokent.security;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import com.nimbusds.jose.jwk.source.ImmutableSecret;

/**
 * The browser's session with the API: a short JWT the backend signs itself and keeps in an HttpOnly cookie, so no
 * token the page's JavaScript can read is ever needed for an API call. It names the account and when the person
 * last entered their credentials, which is what "end all sign-ins" is checked against.
 *
 * <p>Without a signing key (or with one shorter than 32 bytes) sessions are off: {@link #enabled()} is false and
 * nothing is issued or accepted, so a server missing the key fails closed rather than open.
 */
public final class SessionTokenService {

	/**
	 * {@code __Host-} makes the browser refuse the cookie unless it is Secure, has Path=/ and no Domain: it can only
	 * ever be sent back to the host that set it, never to another *.menton.com.tr.
	 */
	public static final String COOKIE_NAME = "__Host-menton_session";
	/**
	 * An office-hours person's session after an LTI launch from Moodle. They have no Menton account, and the
	 * office-hours pages open inside Moodle's iframe, so this one is SameSite=None and Partitioned (kept per
	 * top-level site) where the Menton session is Lax.
	 */
	public static final String OFFICE_HOURS_COOKIE_NAME = "__Host-menton_office_hours";
	public static final Duration OFFICE_HOURS_TTL = Duration.ofHours(8);

	private static final String ISSUER = "menton-api";
	private static final String SIGNED_IN_AT_CLAIM = "signed_in_at";
	/** Which kind of session a token is: one kind never passes for the other. */
	private static final String KIND_CLAIM = "kind";
	private static final String APP_KIND = "app";
	private static final String OFFICE_HOURS_KIND = "office_hours";
	private static final int MIN_KEY_BYTES = 32;

	public record SessionClaims(UUID userId, @Nullable Instant signedInAt, Instant expiresAt) {
	}

	private final @Nullable NimbusJwtEncoder encoder;
	private final @Nullable NimbusJwtDecoder decoder;
	private final Duration ttl;
	private final Clock clock;

	public SessionTokenService(String signingKey, Duration ttl, Clock clock) {
		this.ttl = ttl;
		this.clock = clock;
		byte[] key = signingKey.getBytes(StandardCharsets.UTF_8);
		if (key.length < MIN_KEY_BYTES) {
			this.encoder = null;
			this.decoder = null;
			return;
		}
		SecretKey secret = new SecretKeySpec(key, "HmacSHA256");
		this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(secret));
		NimbusJwtDecoder nimbusDecoder = NimbusJwtDecoder.withSecretKey(secret).macAlgorithm(MacAlgorithm.HS256)
				.build();
		JwtTimestampValidator expiry = new JwtTimestampValidator(Duration.ofSeconds(30));
		expiry.setClock(clock);
		nimbusDecoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
				List.<OAuth2TokenValidator<Jwt>>of(expiry, new JwtIssuerValidator(ISSUER))));
		this.decoder = nimbusDecoder;
	}

	/** No key: sessions are off. */
	public static SessionTokenService disabled() {
		return new SessionTokenService("", Duration.ZERO, Clock.systemUTC());
	}

	public boolean enabled() {
		return encoder != null;
	}

	public Duration ttl() {
		return ttl;
	}

	public String issue(UUID userId, @Nullable Instant signedInAt) {
		JwtClaimsSet.Builder claims = claims(userId, APP_KIND, ttl);
		if (signedInAt != null) {
			claims.claim(SIGNED_IN_AT_CLAIM, signedInAt.toEpochMilli());
		}
		return encode(claims);
	}

	/** An office-hours person's session, for {@link #OFFICE_HOURS_TTL}. */
	public String issueOfficeHours(UUID officeHoursUserId) {
		return encode(claims(officeHoursUserId, OFFICE_HOURS_KIND, OFFICE_HOURS_TTL));
	}

	private JwtClaimsSet.Builder claims(UUID subject, String kind, Duration lifetime) {
		Instant now = clock.instant();
		return JwtClaimsSet.builder()
				.issuer(ISSUER)
				.subject(subject.toString())
				.claim(KIND_CLAIM, kind)
				.issuedAt(now)
				.expiresAt(now.plus(lifetime));
	}

	private String encode(JwtClaimsSet.Builder claims) {
		if (encoder == null) {
			throw new IllegalStateException("Sessions are not configured");
		}
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
	}

	/**
	 * The session cookie: HttpOnly (the page's JavaScript cannot read it), Secure, SameSite=Lax (other sites'
	 * requests do not carry it). With {@code maxAge} it outlives the browser ("remember me"); without, it ends
	 * when the browser closes. The token inside expires after {@link #ttl()} either way.
	 */
	public static ResponseCookie cookie(String token, @Nullable Duration maxAge) {
		ResponseCookie.ResponseCookieBuilder cookie = ResponseCookie.from(COOKIE_NAME, token)
				.httpOnly(true)
				.secure(true)
				.sameSite("Lax")
				.path("/");
		if (maxAge != null) {
			cookie.maxAge(maxAge);
		}
		return cookie.build();
	}

	/**
	 * The office-hours session cookie: HttpOnly and Secure like the Menton one, but SameSite=None and Partitioned so
	 * it works inside Moodle's iframe, where menton.com.tr is a third party; partitioned, it is kept for that
	 * Moodle alone.
	 */
	public static ResponseCookie officeHoursCookie(String token) {
		return ResponseCookie.from(OFFICE_HOURS_COOKIE_NAME, token)
				.httpOnly(true)
				.secure(true)
				.sameSite("None")
				.partitioned(true)
				.path("/")
				.maxAge(OFFICE_HOURS_TTL)
				.build();
	}

	public static ResponseCookie clearedOfficeHoursCookie() {
		return ResponseCookie.from(OFFICE_HOURS_COOKIE_NAME, "")
				.httpOnly(true)
				.secure(true)
				.sameSite("None")
				.partitioned(true)
				.path("/")
				.maxAge(Duration.ZERO)
				.build();
	}

	/** Tells the browser to drop the session cookie. */
	public static ResponseCookie clearedCookie() {
		return ResponseCookie.from(COOKIE_NAME, "")
				.httpOnly(true)
				.secure(true)
				.sameSite("Lax")
				.path("/")
				.maxAge(Duration.ZERO)
				.build();
	}

	/**
	 * A Menton session's claims, or empty for anything not signed with this key, expired, malformed, or another kind.
	 */
	public Optional<SessionClaims> verify(@Nullable String token) {
		return decode(token, APP_KIND);
	}

	/** The office-hours person a session names, or empty as {@link #verify} would be. */
	public Optional<UUID> verifyOfficeHours(@Nullable String token) {
		return decode(token, OFFICE_HOURS_KIND).map(SessionClaims::userId);
	}

	private Optional<SessionClaims> decode(@Nullable String token, String kind) {
		if (decoder == null || token == null || token.isBlank()) {
			return Optional.empty();
		}
		try {
			Jwt jwt = decoder.decode(token);
			if (!kind.equals(jwt.getClaims().get(KIND_CLAIM))) {
				return Optional.empty();
			}
			Instant expiresAt = jwt.getExpiresAt();
			String subject = jwt.getSubject();
			if (expiresAt == null || subject == null) {
				return Optional.empty();
			}
			Object signedIn = jwt.getClaims().get(SIGNED_IN_AT_CLAIM);
			Instant signedInAt = signedIn instanceof Number millis ? Instant.ofEpochMilli(millis.longValue()) : null;
			return Optional.of(new SessionClaims(UUID.fromString(subject), signedInAt, expiresAt));
		} catch (JwtException | IllegalArgumentException invalid) {
			return Optional.empty();
		}
	}
}
