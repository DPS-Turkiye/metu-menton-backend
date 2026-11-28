package com.dps.teknokent.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class SessionTokenServiceTest {

	private static final String KEY = "a-test-signing-key-of-at-least-32-bytes!";
	private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-000000000811");
	private static final Instant NOW = Instant.parse("2026-11-28T10:00:00Z");

	private static SessionTokenService at(Instant now) {
		return new SessionTokenService(KEY, Duration.ofHours(12), Clock.fixed(now, ZoneOffset.UTC));
	}

	@Test
	void readsBackTheAccountAndWhenThePersonSignedIn() {
		Instant signedInAt = NOW.minusSeconds(90);

		SessionTokenService.SessionClaims claims = at(NOW).verify(at(NOW).issue(USER, signedInAt)).orElseThrow();

		assertThat(claims.userId()).isEqualTo(USER);
		assertThat(claims.signedInAt()).isEqualTo(signedInAt);
		assertThat(claims.expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(12)));
	}

	@Test
	void aSignInWithoutATimeStaysWithoutOne() {
		assertThat(at(NOW).verify(at(NOW).issue(USER, null)).orElseThrow().signedInAt()).isNull();
	}

	@Test
	void anExpiredSessionIsNoSession() {
		String token = at(NOW).issue(USER, NOW);

		assertThat(at(NOW.plus(Duration.ofHours(12)).plusSeconds(31)).verify(token)).isEmpty();
		assertThat(at(NOW.plus(Duration.ofHours(11))).verify(token)).isPresent();
	}

	@Test
	void refusesWhatThisKeyDidNotSignOrSomeoneChanged() {
		SessionTokenService other = new SessionTokenService(
				"another-key-of-at-least-thirty-two-bytes", Duration.ofHours(12), Clock.fixed(NOW, ZoneOffset.UTC));
		String token = at(NOW).issue(USER, NOW);
		String[] parts = token.split("\\.");
		String otherAccount = parts[0] + "." + other.issue(UUID.randomUUID(), NOW).split("\\.")[1] + "." + parts[2];

		assertThat(at(NOW).verify(other.issue(USER, NOW))).isEmpty();
		assertThat(at(NOW).verify(otherAccount)).isEmpty();
		assertThat(at(NOW).verify(parts[0] + "." + parts[1] + ".")).isEmpty();
		assertThat(at(NOW).verify("garbage")).isEmpty();
		assertThat(at(NOW).verify("")).isEmpty();
		assertThat(at(NOW).verify(null)).isEmpty();
	}

	// An office-hours person has no Menton account, and a Menton session is no office-hours session.
	@Test
	void oneKindOfSessionNeverPassesForTheOther() {
		String officeHours = at(NOW).issueOfficeHours(USER);
		String menton = at(NOW).issue(USER, NOW);

		assertThat(at(NOW).verifyOfficeHours(officeHours)).contains(USER);
		assertThat(at(NOW).verify(officeHours)).isEmpty();
		assertThat(at(NOW).verifyOfficeHours(menton)).isEmpty();
		assertThat(at(NOW.plus(SessionTokenService.OFFICE_HOURS_TTL).plusSeconds(31)).verifyOfficeHours(officeHours))
				.isEmpty();
	}

	@Test
	void theOfficeHoursCookieWorksInsideMoodlesFrame() {
		assertThat(SessionTokenService.officeHoursCookie("t").toString())
				.startsWith("__Host-menton_office_hours=t;")
				.contains("HttpOnly", "Secure", "SameSite=None", "Partitioned", "Path=/", "Max-Age=28800");
		assertThat(SessionTokenService.clearedOfficeHoursCookie().toString()).contains("Max-Age=0", "Partitioned");
	}

	@Test
	void withoutALongEnoughKeySessionsAreOff() {
		for (SessionTokenService off : new SessionTokenService[] { SessionTokenService.disabled(),
				new SessionTokenService("too-short", Duration.ofHours(12), Clock.systemUTC()) }) {
			assertThat(off.enabled()).isFalse();
			assertThat(off.verify(at(NOW).issue(USER, NOW))).isEmpty();
			assertThatThrownBy(() -> off.issue(USER, NOW)).isInstanceOf(IllegalStateException.class);
		}
		assertThat(at(NOW).enabled()).isTrue();
	}

	@Test
	void theCookieIsHostOnlyHttpOnlySecureAndLax() {
		String remembered = SessionTokenService.cookie("t", Duration.ofHours(12)).toString();
		String forThisVisit = SessionTokenService.cookie("t", null).toString();

		assertThat(remembered).startsWith("__Host-menton_session=t;").contains("Path=/", "Secure", "HttpOnly",
				"SameSite=Lax", "Max-Age=43200").doesNotContain("Domain");
		assertThat(forThisVisit).contains("HttpOnly", "Secure", "SameSite=Lax").doesNotContain("Max-Age");
		assertThat(SessionTokenService.clearedCookie().toString()).startsWith("__Host-menton_session=;")
				.contains("Max-Age=0", "Path=/", "Secure");
	}
}
