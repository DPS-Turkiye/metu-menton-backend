package com.dps.teknokent.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.exception.InvalidRequestException;

class CurrentActorTest {

	private static final UUID SIGNED_IN = UUID.fromString("20000000-0000-0000-0000-000000000001");
	private static final UUID CLAIMED = UUID.fromString("20000000-0000-0000-0000-000000000002");

	@AfterEach
	void clearContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void prefersTheVerifiedBearerUserOverTheClaimedActor() {
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				new AppUserPrincipal(SIGNED_IN, "founder@dongu.co", UserRole.MENTEE, UserAccountStatus.APPROVED, "uid"),
				null, List.of()));

		assertThat(CurrentActor.resolve(CLAIMED)).isEqualTo(SIGNED_IN);
	}

	@Test
	void neverActsAsTheNamedActorWithoutAnAccountSession() {
		assertUnauthorized(() -> CurrentActor.resolve(CLAIMED));
		assertUnauthorized(() -> CurrentActor.resolve(null));

		signIn("anonymousUser");
		assertUnauthorized(() -> CurrentActor.resolve(CLAIMED));

		signIn(new FirebaseIdentity("uid-new", "yeni@dongu.co", true));
		assertUnauthorized(() -> CurrentActor.resolve(CLAIMED));

		signIn(new OfficeHoursPrincipal(CLAIMED));
		assertUnauthorized(() -> CurrentActor.resolve(CLAIMED));
	}

	// Before the account exists the bearer filter leaves only the Firebase login as the principal.
	@Test
	void theFirebaseUidComesFromTheLoginItselfDuringOnboarding() {
		signIn(new FirebaseIdentity("uid-new", "yeni@dongu.co", true));

		assertThat(CurrentActor.firebaseUid()).isEqualTo("uid-new");
	}

	@Test
	void theFirebaseUidOfASignedInAccountIsTheOneItsTokenCarried() {
		signIn(account("uid-known"));

		assertThat(CurrentActor.firebaseUid()).isEqualTo("uid-known");
	}

	@Test
	void thereIsNoFirebaseUidWithoutAFirebaseSession() {
		assertThatThrownBy(CurrentActor::firebaseUid).isInstanceOf(InvalidRequestException.class);

		signIn("anonymousUser");
		assertThatThrownBy(CurrentActor::firebaseUid).isInstanceOf(InvalidRequestException.class);

		signIn(account(null));
		assertThatThrownBy(CurrentActor::firebaseUid).isInstanceOf(InvalidRequestException.class);

		signIn(account(" "));
		assertThatThrownBy(CurrentActor::firebaseUid).isInstanceOf(InvalidRequestException.class);
	}

	@Test
	void aGraveActionTakesOnlyTheSignedInAccount() {
		assertThatThrownBy(CurrentActor::requireSignedIn).isInstanceOfSatisfying(ResponseStatusException.class,
				exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

		signIn("anonymousUser");
		assertThatThrownBy(CurrentActor::requireSignedIn).isInstanceOfSatisfying(ResponseStatusException.class,
				exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

		signIn(new FirebaseIdentity("uid-new", "yeni@dongu.co", true));
		assertThatThrownBy(CurrentActor::requireSignedIn).isInstanceOfSatisfying(ResponseStatusException.class,
				exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

		signIn(account("uid"));
		assertThat(CurrentActor.requireSignedIn()).isEqualTo(SIGNED_IN);
	}

	@Test
	void theSignInTimeComesOnlyFromAnAccountSession() {
		assertThat(CurrentActor.signedInAt()).isNull();

		signIn(new FirebaseIdentity("uid-new", "yeni@dongu.co", true));
		assertThat(CurrentActor.signedInAt()).isNull();

		Instant at = Instant.parse("2026-11-28T09:00:00Z");
		signIn(new AppUserPrincipal(SIGNED_IN, "founder@dongu.co", UserRole.MENTEE, Set.of(UserRole.MENTEE),
				UserAccountStatus.APPROVED, "uid", at));
		assertThat(CurrentActor.signedInAt()).isEqualTo(at);
	}

	@Test
	void theOfficeHoursPersonComesOnlyFromAnOfficeHoursSession() {
		assertForbidden(CurrentActor::officeHoursUser);

		signIn(account("uid"));
		assertForbidden(CurrentActor::officeHoursUser);

		signIn(new OfficeHoursPrincipal(CLAIMED));
		assertThat(CurrentActor.officeHoursUser()).isEqualTo(CLAIMED);
	}

	@Test
	void anOfficeHoursEndpointServesOnlyTheSessionsOwnPerson() {
		assertForbidden(() -> CurrentActor.requireOfficeHoursUser(CLAIMED));

		signIn(account("uid"));
		assertForbidden(() -> CurrentActor.requireOfficeHoursUser(SIGNED_IN));

		signIn(new OfficeHoursPrincipal(CLAIMED));
		assertForbidden(() -> CurrentActor.requireOfficeHoursUser(SIGNED_IN));
		assertThat(CurrentActor.requireOfficeHoursUser(CLAIMED)).isEqualTo(CLAIMED);
	}

	private static void assertForbidden(ThrowingCallable call) {
		assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class,
				exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
	}

	private static void assertUnauthorized(ThrowingCallable call) {
		assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class,
				exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
	}

	private static AppUserPrincipal account(String firebaseUid) {
		return new AppUserPrincipal(SIGNED_IN, "founder@dongu.co", UserRole.MENTEE, UserAccountStatus.APPROVED,
				firebaseUid);
	}

	private static void signIn(Object principal) {
		SecurityContextHolder.getContext().setAuthentication(
				new UsernamePasswordAuthenticationToken(principal, null, List.of()));
	}
}
