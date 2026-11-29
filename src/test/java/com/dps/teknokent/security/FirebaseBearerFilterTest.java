package com.dps.teknokent.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.OfficeHoursUserRepository;

import jakarta.servlet.http.Cookie;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FirebaseBearerFilterTest {

	private static final UUID USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000811");
	private static final UUID OTHER_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000822");

	@Mock
	private FirebaseTokenVerifier firebaseTokenVerifier;

	@Mock
	private AppUserRepository appUserRepository;

	@Mock
	private OfficeHoursUserRepository officeHoursUsers;

	private static final String APP_ORIGIN = "https://menton.com.tr";
	private final SessionTokenService sessions = new SessionTokenService(
			"a-test-signing-key-of-at-least-32-bytes!", Duration.ofHours(12), Clock.systemUTC());

	private FirebaseBearerFilter filter;

	@BeforeEach
	void buildFilter() {
		filter = new FirebaseBearerFilter(firebaseTokenVerifier, appUserRepository, sessions, List.of(APP_ORIGIN),
				officeHoursUsers::existsById);
		when(officeHoursUsers.existsById(USER_ID)).thenReturn(true);
	}

	@AfterEach
	void clearContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void ignoresRequestsWithoutBearerHeader() throws Exception {
		MockHttpServletRequest request = request("/api/users", null);
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		assertThat(chain.getRequest()).isNotNull();
		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
		verify(firebaseTokenVerifier, never()).verify(any());
	}

	@Test
	void rejectsBearerWhenFirebaseIsNotConfigured() throws Exception {
		when(firebaseTokenVerifier.enabled()).thenReturn(false);

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("/api/users", "Bearer token"), response, chain);

		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(chain.getRequest()).isNull();
	}

	@Test
	void rejectsInvalidToken() throws Exception {
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("broken")).thenReturn(Optional.empty());

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("/api/users", "Bearer broken"), response, chain);

		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(chain.getRequest()).isNull();
	}

	// "Invalid token" would send the frontend to sign-in or registration during a Firebase outage.
	@Test
	void answersServiceUnavailableWhenFirebaseCannotBeAsked() throws Exception {
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenThrow(new FirebaseUnavailableException(new RuntimeException("timeout")));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("/api/auth/me", "Bearer good"), response, chain);

		assertThat(response.getStatus()).isEqualTo(503);
		assertThat(chain.getRequest()).isNull();
	}

	// A login deleted and created again in Firebase signs in with a new uid; the old one would stay behind.
	@Test
	void replacesAStaleFirebaseUidWhenTheAccountIsFoundByEmail() throws Exception {
		AppUser user = user(UserAccountStatus.APPROVED);
		user.setFirebaseUid("uid-old");

		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-new", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-new")).thenReturn(Optional.empty());
		when(appUserRepository.findByEmailIgnoreCase("ayse@startup.com")).thenReturn(Optional.of(user));

		filter.doFilter(request("/api/auth/me", "Bearer good"), new MockHttpServletResponse(), new MockFilterChain());

		assertThat(user.getFirebaseUid()).isEqualTo("uid-new");
		verify(appUserRepository).save(user);
	}

	@Test
	void authenticatesApprovedUserAndBacksfillsFirebaseUid() throws Exception {
		AppUser user = user(UserAccountStatus.APPROVED);
		user.setFirebaseUid(null);

		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.empty());
		when(appUserRepository.findByEmailIgnoreCase("ayse@startup.com")).thenReturn(Optional.of(user));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("/api/auth/me", "Bearer good"), response, chain);

		assertThat(chain.getRequest()).isNotNull();
		assertThat(user.getFirebaseUid()).isEqualTo("uid-1");
		verify(appUserRepository).save(user);

		Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
		assertThat(principal).isInstanceOf(AppUserPrincipal.class);
		assertThat(((AppUserPrincipal) principal).id()).isEqualTo(USER_ID);
	}

	// Firebase lets anyone create an unverified login for an address that has none yet (E1).
	@Test
	void neverHandsARowToAnUnverifiedLoginThatOnlyMatchesByEmail() throws Exception {
		AppUser user = user(UserAccountStatus.APPROVED);
		user.setFirebaseUid(null);
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-stranger", "ayse@startup.com", false)));
		when(appUserRepository.findByFirebaseUid("uid-stranger")).thenReturn(Optional.empty());
		when(appUserRepository.findByEmailIgnoreCase("ayse@startup.com")).thenReturn(Optional.of(user));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();
		filter.doFilter(request("/api/auth/me", "Bearer good"), response, chain);

		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(chain.getRequest()).isNull();
		assertThat(user.getFirebaseUid()).isNull();
		verify(appUserRepository, never()).findByEmailIgnoreCase(any());
		verify(appUserRepository, never()).save(any());
	}

	// An OTG login is bound to a row only by InstitutionLoginService, which checks which OTG person holds it.
	@Test
	void neverHandsARowToAnOtgLoginThatOnlyMatchesByEmail() throws Exception {
		AppUser user = user(UserAccountStatus.APPROVED);
		user.setFirebaseUid("firebase-email-login");
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("otg_a72ab40d", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("otg_a72ab40d")).thenReturn(Optional.empty());

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();
		filter.doFilter(request("/api/auth/me", "Bearer good"), response, chain);

		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(chain.getRequest()).isNull();
		assertThat(user.getFirebaseUid()).isEqualTo("firebase-email-login");
		verify(appUserRepository, never()).findByEmailIgnoreCase(any());
	}

	// The same for ODTÜ's CAS: its logins reach a row through InstitutionLoginService and nowhere else.
	@Test
	void neverHandsARowToACasLoginThatOnlyMatchesByEmail() throws Exception {
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("odtu-cas_idari1", "idari1@metu.edu.tr", true)));
		when(appUserRepository.findByFirebaseUid("odtu-cas_idari1")).thenReturn(Optional.empty());

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();
		filter.doFilter(request("/api/auth/me", "Bearer good"), response, chain);

		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(chain.getRequest()).isNull();
		verify(appUserRepository, never()).findByEmailIgnoreCase(any());
	}

	// Seeded coordinators are created unverified and bound by uid; the check only guards the email fallback.
	@Test
	void anUnverifiedLoginAlreadyBoundByUidStillSignsIn() throws Exception {
		AppUser user = user(UserAccountStatus.APPROVED);
		user.setFirebaseUid("uid-1");
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", false)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(user));

		MockFilterChain chain = new MockFilterChain();
		filter.doFilter(request("/api/auth/me", "Bearer good"), new MockHttpServletResponse(), chain);

		assertThat(chain.getRequest()).isNotNull();
		assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal())
				.isInstanceOf(AppUserPrincipal.class);
	}

	@Test
	void neverHandsAnAdminOrCoordinatorRowToALoginThatOnlyMatchesByEmail() throws Exception {
		for (UserRole role : new UserRole[] { UserRole.ADMIN, UserRole.COORDINATOR }) {
			AppUser privileged = user(UserAccountStatus.APPROVED);
			privileged.setRole(role);
			privileged.setFirebaseUid(null);
			when(firebaseTokenVerifier.enabled()).thenReturn(true);
			when(firebaseTokenVerifier.verify("good"))
					.thenReturn(Optional.of(new FirebaseIdentity("uid-stranger", "ayse@startup.com", true)));
			when(appUserRepository.findByFirebaseUid("uid-stranger")).thenReturn(Optional.empty());
			when(appUserRepository.findByEmailIgnoreCase("ayse@startup.com")).thenReturn(Optional.of(privileged));

			MockHttpServletResponse response = new MockHttpServletResponse();
			MockFilterChain chain = new MockFilterChain();
			filter.doFilter(request("/api/users", "Bearer good"), response, chain);

			assertThat(response.getStatus()).isEqualTo(401);
			assertThat(chain.getRequest()).isNull();
			assertThat(privileged.getFirebaseUid()).isNull();
			SecurityContextHolder.clearContext();
		}
		verify(appUserRepository, never()).save(any());
	}

	@Test
	void grantsOneAuthorityPerActivePermission() throws Exception {
		AppUser user = user(UserAccountStatus.APPROVED);
		user.setFirebaseUid("uid-1");
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(user));

		filter.doFilter(request("/api/auth/me", "Bearer good"), new MockHttpServletResponse(), new MockFilterChain());

		var authentication = SecurityContextHolder.getContext().getAuthentication();
		assertThat(authentication.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_MENTEE");
		assertThat(((AppUserPrincipal) authentication.getPrincipal()).permissions()).containsExactly(UserRole.MENTEE);
	}

	@Test
	void aRevokedPrimaryGrantDoesNotBecomeASpringAuthority() throws Exception {
		AppUser user = user(UserAccountStatus.APPROVED);
		user.setFirebaseUid("uid-1");
		@SuppressWarnings("unchecked") // getField returns Object; the field is a List<AppUserPermission>.
		var grants = (java.util.List<com.dps.teknokent.entity.AppUserPermission>) org.springframework.test.util.ReflectionTestUtils
				.getField(user, "permissions");
		grants.getFirst().setStatus(com.dps.teknokent.domain.PermissionStatus.REVOKED);
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(user));

		filter.doFilter(request("/api/auth/me", "Bearer good"), new MockHttpServletResponse(), new MockFilterChain());

		assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities()).isEmpty();
	}

	@Test
	void anAdminLinkedByUidSignsIn() throws Exception {
		AppUser admin = user(UserAccountStatus.APPROVED);
		admin.setRole(UserRole.ADMIN);
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "it@menton.test", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(admin));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();
		filter.doFilter(request("/api/auth/me", "Bearer good"), response, chain);

		assertThat(chain.getRequest()).isNotNull();
		Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
		assertThat(((AppUserPrincipal) principal).role()).isEqualTo(UserRole.ADMIN);
	}

	// An admin's deletion clears the uid and the address, so this row should never be found; if one ever were,
	// the login must read as "not registered", which sends the person to sign-up.
	@Test
	void aDeletedAccountsTombstoneIsNeverSignedIn() throws Exception {
		AppUser tombstone = user(UserAccountStatus.DELETED);
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(tombstone));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();
		filter.doFilter(request("/api/auth/me", "Bearer good"), response, chain);

		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(chain.getRequest()).isNull();
		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
		verify(appUserRepository, never()).save(any());
	}

	// The deletion takes its actor from the token alone, so it is the one admin path a token may reach.
	@Test
	void anAdminsOwnTokenReachesTheUserDeletion() throws Exception {
		AppUser admin = user(UserAccountStatus.APPROVED);
		admin.setRole(UserRole.ADMIN);
		signsInAs(admin);

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();
		filter.doFilter(request("POST", "/api/admin/users/" + OTHER_USER_ID + "/delete", "Bearer good"), response,
				chain);

		assertThat(chain.getRequest()).isNotNull();
		Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
		assertThat(((AppUserPrincipal) principal).id()).isEqualTo(USER_ID);
		SecurityContextHolder.clearContext();

	}

	// Moving or removing a student takes its actor from the token alone; the GET of the same path stays off.
	@Test
	void anAdminsOwnTokenReachesAStudentsProgramChangeButNotItsRead() throws Exception {
		AppUser admin = user(UserAccountStatus.APPROVED);
		admin.setRole(UserRole.ADMIN);
		signsInAs(admin);
		String path = "/api/admin/users/" + OTHER_USER_ID + "/program";

		for (String method : new String[] { "PUT", "DELETE" }) {
			MockHttpServletResponse response = new MockHttpServletResponse();
			MockFilterChain chain = new MockFilterChain();
			filter.doFilter(request(method, path, "Bearer good"), response, chain);
			assertThat(chain.getRequest()).as(method).isNotNull();
			SecurityContextHolder.clearContext();
		}

	}

	// The read takes its actor from the token, so the coordinator's own token may reach it and be counted
	// against their own parse budget. Nothing else under /api/coordinator opens up.
	@Test
	void aTokenReachesTheWeeklyProgramRead() throws Exception {
		AppUser coordinator = user(UserAccountStatus.APPROVED);
		coordinator.setRole(UserRole.COORDINATOR);
		signsInAs(coordinator);
		String read = "/api/coordinator/programs/" + OTHER_USER_ID + "/weekly-program/read";

		MockFilterChain chain = new MockFilterChain();
		filter.doFilter(request("POST", read, "Bearer good"), new MockHttpServletResponse(), chain);

		assertThat(chain.getRequest()).isNotNull();
		Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
		assertThat(((AppUserPrincipal) principal).id()).isEqualTo(USER_ID);
		SecurityContextHolder.clearContext();

	}

	// With the proxy gone every API path is the browser's: the filter only says who is calling, and each service
	// decides what that caller may do.
	@Test
	void anApprovedAccountsTokenOrSessionReachesAnyPath() throws Exception {
		AppUser user = user(UserAccountStatus.APPROVED);
		signsInAs(user);
		when(appUserRepository.findById(USER_ID)).thenReturn(Optional.of(user));
		String session = sessions.issue(USER_ID, Instant.now());
		for (String[] call : new String[][] {
				{ "GET", "/api/users" },
				{ "GET", "/api/users/" + OTHER_USER_ID + "/profile" },
				{ "GET", "/api/meetings" },
				{ "GET", "/api/coordinator/programs/" + OTHER_USER_ID + "/attendance" } }) {
			MockFilterChain withToken = new MockFilterChain();
			filter.doFilter(request(call[0], call[1], "Bearer good"), new MockHttpServletResponse(), withToken);
			assertThat(withToken.getRequest()).as("token " + call[1]).isNotNull();
			SecurityContextHolder.clearContext();

			MockFilterChain withCookie = new MockFilterChain();
			filter.doFilter(withSession(request(call[0], call[1], null), session), new MockHttpServletResponse(),
					withCookie);
			assertThat(withCookie.getRequest()).as("session " + call[1]).isNotNull();
			SecurityContextHolder.clearContext();
		}
	}

	@Test
	void letsATokenReachTheBrowserPaths() throws Exception {
		signsInAs(user(UserAccountStatus.APPROVED));
		for (String[] call : new String[][] {
				{ "GET", "/api/auth/me" },
				{ "GET", "/api/documents" },
				{ "POST", "/api/documents" },
				{ "POST", "/api/profile-analyses" },
				{ "POST", "/api/profile-analyses/preview" },
				{ "GET", "/api/notifications" },
				{ "POST", "/api/notifications/read-all" },
				{ "POST", "/api/assistant/bots" },
				{ "GET", "/api/assistant/transcripts/google_meet/abc-defg-hij" },
				{ "DELETE", "/api/assistant/bots/google_meet/abc-defg-hij" },
				{ "POST", "/api/assistant/bots/google_meet/abc-defg-hij/report" },
				{ "GET", "/api/users/" + USER_ID + "/profile" },
				{ "PUT", "/api/users/" + USER_ID + "/profile" },
				{ "GET", "/api/mentors/" + USER_ID },
				{ "PUT", "/api/mentors/" + USER_ID },
				{ "GET", "/api/mentors/" + USER_ID + "/availability" },
				{ "POST", "/api/mentors/" + USER_ID + "/availability" },
				{ "DELETE", "/api/mentors/" + USER_ID + "/availability/" + OTHER_USER_ID },
				{ "GET", "/api/mentors/" + USER_ID + "/availability-rules" },
				{ "POST", "/api/mentors/" + USER_ID + "/availability-rules" },
				{ "GET", "/api/mentors/" + USER_ID + "/availability-settings" },
				{ "PUT", "/api/mentors/" + USER_ID + "/availability-settings" },
				{ "GET", "/api/student/profile-completion" },
				{ "PUT", "/api/student/profile-completion" } }) {
			MockFilterChain chain = new MockFilterChain();

			filter.doFilter(request(call[0], call[1], "Bearer good"), new MockHttpServletResponse(), chain);

			assertThat(chain.getRequest()).as(call[0] + " " + call[1]).isNotNull();
			SecurityContextHolder.clearContext();
		}
	}

	private void signsInAs(AppUser user) {
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", user.getEmail(), true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(user));
	}

	@Test
	void forbidsPendingAccount() throws Exception {
		AppUser user = user(UserAccountStatus.PENDING);

		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(user));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("/api/users", "Bearer good"), response, chain);

		assertThat(response.getStatus()).isEqualTo(403);
		assertThat(chain.getRequest()).isNull();
	}

	@Test
	void letsPendingAccountReadItsOwnStatus() throws Exception {
		AppUser user = user(UserAccountStatus.PENDING);

		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(user));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("/api/auth/me", "Bearer good"), response, chain);

		assertThat(chain.getRequest()).isNotNull();
		Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
		assertThat(principal).isInstanceOf(AppUserPrincipal.class);
		assertThat(((AppUserPrincipal) principal).status()).isEqualTo(UserAccountStatus.PENDING);
	}

	@Test
	void letsPendingAccountSaveItsLanguage() throws Exception {
		signsInAs(user(UserAccountStatus.PENDING));
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("PUT", "/api/auth/me/language", "Bearer good"), new MockHttpServletResponse(), chain);

		assertThat(chain.getRequest()).isNotNull();
	}

	@Test
	void rejectsUnknownAccountOutsideRegistration() throws Exception {
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "yeni@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.empty());
		when(appUserRepository.findByEmailIgnoreCase("yeni@startup.com")).thenReturn(Optional.empty());

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("/api/users", "Bearer good"), response, chain);

		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(chain.getRequest()).isNull();
	}

	@Test
	void aVerifiedLoginWithoutAnAccountMayPreviewItsCv() throws Exception {
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "yeni@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.empty());
		when(appUserRepository.findByEmailIgnoreCase("yeni@startup.com")).thenReturn(Optional.empty());
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("POST", "/api/profile-analyses/preview", "Bearer good"),
				new MockHttpServletResponse(), chain);

		assertThat(chain.getRequest()).isNotNull();
		assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
				.extracting(Object::toString).containsExactly("ROLE_REGISTERING");
	}

	// Throwaway e-mail/password logins cost nothing to make; each would otherwise buy its own OCR and AI budget.
	@Test
	void anUnverifiedLoginWithoutAnAccountCannotPreviewACv() throws Exception {
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-bot", "bot@example.com", false)));
		when(appUserRepository.findByFirebaseUid("uid-bot")).thenReturn(Optional.empty());

		for (String path : List.of("/api/profile-analyses/preview",
				"/api/profile-analyses/preview/documents/7f1c0f5e-0000-4000-8000-000000000001")) {
			MockHttpServletResponse response = new MockHttpServletResponse();
			MockFilterChain chain = new MockFilterChain();

			filter.doFilter(request("POST", path, "Bearer good"), response, chain);

			assertThat(response.getStatus()).isEqualTo(403);
			assertThat(response.getContentAsString()).contains("Verify your e-mail address first");
			assertThat(chain.getRequest()).isNull();
			assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
		}
	}

	@Test
	void allowsOnboardingDraftWithoutExistingAccount() throws Exception {
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "yeni@startup.com", true)));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("/api/onboarding/draft", "Bearer good"), response, chain);

		assertThat(chain.getRequest()).isNotNull();
		Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
		assertThat(principal).isEqualTo(new FirebaseIdentity("uid-1", "yeni@startup.com", true));
	}

	@Test
	void allowsRegistrationWithoutExistingAccount() throws Exception {
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "yeni@startup.com", true)));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("/api/auth/register/founder", "Bearer good"), response, chain);

		assertThat(chain.getRequest()).isNotNull();
		Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
		assertThat(principal).isEqualTo(new FirebaseIdentity("uid-1", "yeni@startup.com", true));
	}

	// Sign-up and onboarding need no account, but must not be a way around "end all sign-ins" or a deletion.
	@Test
	void anEndedSignInOrADeletedAccountsLoginGetsNoFurtherThroughSignUp() throws Exception {
		Instant endedAt = Instant.now().minusSeconds(600);
		AppUser ended = user(UserAccountStatus.PENDING);
		ended.setSignInsRevokedAt(endedAt);
		AppUser deleted = user(UserAccountStatus.DELETED);
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("old")).thenReturn(Optional.of(
				new FirebaseIdentity("uid-1", ended.getEmail(), true, endedAt.minusSeconds(60))));
		when(firebaseTokenVerifier.verify("later")).thenReturn(Optional.of(
				new FirebaseIdentity("uid-1", ended.getEmail(), true, endedAt.plusSeconds(60))));

		for (String path : List.of("/api/auth/register/founder", "/api/onboarding/draft")) {
			when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(ended));
			MockHttpServletResponse old = new MockHttpServletResponse();
			MockFilterChain oldChain = new MockFilterChain();
			filter.doFilter(request(path, "Bearer old"), old, oldChain);
			assertThat(old.getStatus()).as(path).isEqualTo(401);
			assertThat(oldChain.getRequest()).as(path).isNull();

			MockFilterChain laterChain = new MockFilterChain();
			filter.doFilter(request(path, "Bearer later"), new MockHttpServletResponse(), laterChain);
			assertThat(laterChain.getRequest()).as(path + ", signed in again since").isNotNull();
			SecurityContextHolder.clearContext();

			when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(deleted));
			MockHttpServletResponse gone = new MockHttpServletResponse();
			MockFilterChain goneChain = new MockFilterChain();
			filter.doFilter(request(path, "Bearer later"), gone, goneChain);
			assertThat(gone.getStatus()).as(path).isEqualTo(401);
			assertThat(goneChain.getRequest()).as(path).isNull();
			assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
		}
	}

	@Test
	void letsPendingAccountUploadDocuments() throws Exception {
		AppUser user = user(UserAccountStatus.PENDING);

		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(user));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("POST", "/api/documents", "Bearer good"), response, chain);

		assertThat(chain.getRequest()).isNotNull();
		Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
		assertThat(principal).isInstanceOf(AppUserPrincipal.class);
	}

	@Test
	void letsPendingAccountParseItsUploadedCv() throws Exception {
		AppUser user = mentor(UserAccountStatus.PENDING);

		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(user));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(
				request("POST", "/api/profile-analyses/preview/documents/7f1c0f5e-0000-4000-8000-000000000001",
						"Bearer good"),
				response,
				chain);

		assertThat(chain.getRequest()).isNotNull();
		assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal())
				.isInstanceOf(AppUserPrincipal.class);
	}

	@Test
	void stillForbidsPendingAccountOtherProfileAnalysisWrites() throws Exception {
		AppUser user = mentor(UserAccountStatus.PENDING);

		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(user));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("POST", "/api/profile-analyses/manual", "Bearer good"), response, chain);

		assertThat(response.getStatus()).isEqualTo(403);
		assertThat(chain.getRequest()).isNull();
	}

	@Test
	void letsPendingAccountListItsOwnDocuments() throws Exception {
		AppUser user = user(UserAccountStatus.PENDING);

		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(user));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("GET", "/api/documents", "Bearer good"), response, chain);

		assertThat(chain.getRequest()).isNotNull();
		Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
		assertThat(principal).isInstanceOf(AppUserPrincipal.class);
	}

	@Test
	void letsPendingMentorUpdateItsOwnProfile() throws Exception {
		AppUser mentor = mentor(UserAccountStatus.PENDING);

		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(mentor));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("PUT", "/api/mentors/" + USER_ID, "Bearer good"), response, chain);

		assertThat(chain.getRequest()).isNotNull();
	}

	@Test
	void forbidsPendingMentorUpdatingSomebodyElsesProfile() throws Exception {
		AppUser mentor = mentor(UserAccountStatus.PENDING);

		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(mentor));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("PUT", "/api/mentors/" + OTHER_USER_ID, "Bearer good"), response, chain);

		assertThat(response.getStatus()).isEqualTo(403);
		assertThat(chain.getRequest()).isNull();
	}

	@Test
	void carveOutIsLimitedToWrites() throws Exception {
		AppUser mentor = mentor(UserAccountStatus.PENDING);

		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(mentor));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("GET", "/api/mentors/" + USER_ID, "Bearer good"), response, chain);

		assertThat(response.getStatus()).isEqualTo(403);
		assertThat(chain.getRequest()).isNull();
	}

	@Test
	void carveOutDoesNotApplyToMentees() throws Exception {
		AppUser mentee = user(UserAccountStatus.PENDING);

		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(mentee));

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request("PUT", "/api/mentors/" + USER_ID, "Bearer good"), response, chain);

		assertThat(response.getStatus()).isEqualTo(403);
		assertThat(chain.getRequest()).isNull();
	}

	@Test
	void letsPendingMentorSaveItsOwnAvailabilitySettingsOnly() throws Exception {
		AppUser mentor = mentor(UserAccountStatus.PENDING);

		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(mentor));

		MockFilterChain own = new MockFilterChain();
		filter.doFilter(request("PUT", "/api/mentors/" + USER_ID + "/availability-settings", "Bearer good"),
				new MockHttpServletResponse(), own);
		assertThat(own.getRequest()).isNotNull();

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain other = new MockFilterChain();
		filter.doFilter(request("PUT", "/api/mentors/" + OTHER_USER_ID + "/availability-settings", "Bearer good"),
				response, other);
		assertThat(response.getStatus()).isEqualTo(403);
		assertThat(other.getRequest()).isNull();
	}

	@Test
	void letsPendingAccountUpdateItsOwnUserProfileOnly() throws Exception {
		AppUser mentee = user(UserAccountStatus.PENDING);

		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("good"))
				.thenReturn(Optional.of(new FirebaseIdentity("uid-1", "ayse@startup.com", true)));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(mentee));

		MockFilterChain own = new MockFilterChain();
		filter.doFilter(request("PUT", "/api/users/" + USER_ID + "/profile", "Bearer good"),
				new MockHttpServletResponse(), own);
		assertThat(own.getRequest()).isNotNull();

		MockFilterChain read = new MockFilterChain();
		filter.doFilter(request("GET", "/api/users/" + USER_ID + "/profile", "Bearer good"),
				new MockHttpServletResponse(), read);
		assertThat(read.getRequest()).isNotNull();

		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain other = new MockFilterChain();
		filter.doFilter(request("PUT", "/api/users/" + OTHER_USER_ID + "/profile", "Bearer good"), response, other);
		assertThat(response.getStatus()).isEqualTo(403);
		assertThat(other.getRequest()).isNull();
	}

	// --- The session cookie: the backend's own token, traded once for a Firebase sign-in. ---

	@Test
	void aSessionCookieSignsInAsItsAccount() throws Exception {
		Instant signedInAt = Instant.now().minusSeconds(60);
		when(appUserRepository.findById(USER_ID)).thenReturn(Optional.of(user(UserAccountStatus.APPROVED)));
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(withSession(request("/api/auth/me", null), sessions.issue(USER_ID, signedInAt)),
				new MockHttpServletResponse(), chain);

		assertThat(chain.getRequest()).isNotNull();
		AppUserPrincipal principal = (AppUserPrincipal) SecurityContextHolder.getContext().getAuthentication()
				.getPrincipal();
		assertThat(principal.id()).isEqualTo(USER_ID);
		assertThat(principal.signedInAt()).isEqualTo(Instant.ofEpochMilli(signedInAt.toEpochMilli()));
	}

	// A stale cookie must not break the public paths (finishing an institution sign-in, say); the protected ones
	// still answer 401 from the security chain's entry point.
	@Test
	void clearsACookieItDidNotSignAndGoesOnSignedOut() throws Exception {
		SessionTokenService elsewhere = new SessionTokenService(
				"another-key-of-at-least-thirty-two-bytes", Duration.ofHours(12), Clock.systemUTC());
		for (String token : List.of(elsewhere.issue(USER_ID, Instant.now()), "not-a-jwt")) {
			MockHttpServletResponse response = new MockHttpServletResponse();
			MockFilterChain chain = new MockFilterChain();

			filter.doFilter(withSession(request("POST", "/api/auth/institution/odtu/complete", null), token),
					response, chain);

			assertSignedOutWithCleared(response, chain, SessionTokenService.COOKIE_NAME);
		}
	}

	@Test
	void endAllSignInsEndsEarlierSessionsAndTokensButNotLaterOnes() throws Exception {
		Instant endedAt = Instant.now().minusSeconds(600);
		AppUser user = user(UserAccountStatus.APPROVED);
		user.setSignInsRevokedAt(endedAt);
		when(appUserRepository.findById(USER_ID)).thenReturn(Optional.of(user));
		when(firebaseTokenVerifier.enabled()).thenReturn(true);
		when(firebaseTokenVerifier.verify("old")).thenReturn(Optional.of(
				new FirebaseIdentity("uid-1", user.getEmail(), true, endedAt.minusSeconds(60))));
		when(appUserRepository.findByFirebaseUid("uid-1")).thenReturn(Optional.of(user));

		MockHttpServletResponse oldSession = new MockHttpServletResponse();
		MockFilterChain oldSessionChain = new MockFilterChain();
		filter.doFilter(withSession(request("/api/auth/me", null), sessions.issue(USER_ID, endedAt.minusSeconds(60))),
				oldSession, oldSessionChain);
		assertSignedOutWithCleared(oldSession, oldSessionChain, SessionTokenService.COOKIE_NAME);

		MockHttpServletResponse oldToken = new MockHttpServletResponse();
		filter.doFilter(request("/api/auth/me", "Bearer old"), oldToken, new MockFilterChain());
		assertThat(oldToken.getStatus()).isEqualTo(401);

		MockFilterChain later = new MockFilterChain();
		filter.doFilter(withSession(request("/api/auth/me", null), sessions.issue(USER_ID, endedAt.plusSeconds(60))),
				new MockHttpServletResponse(), later);
		assertThat(later.getRequest()).isNotNull();
	}

	@Test
	void aDeletedAccountsSessionIsOver() throws Exception {
		when(appUserRepository.findById(USER_ID)).thenReturn(Optional.of(user(UserAccountStatus.DELETED)));
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(withSession(request("/api/auth/me", null), sessions.issue(USER_ID, Instant.now())),
				response, chain);

		assertSignedOutWithCleared(response, chain, SessionTokenService.COOKIE_NAME);
	}

	// The cookie rides on every request to the API host, whichever page sent it; a change must come from the app.
	@Test
	void aChangeOnTheCookieMustComeFromTheAppsOrigin() throws Exception {
		when(appUserRepository.findById(USER_ID)).thenReturn(Optional.of(user(UserAccountStatus.APPROVED)));
		String session = sessions.issue(USER_ID, Instant.now());
		String ownProfile = "/api/users/" + USER_ID + "/profile";

		for (String origin : new String[] { "https://evil.example", "https://mail.menton.com.tr", null }) {
			MockHttpServletRequest put = withSession(request("PUT", ownProfile, null), session);
			if (origin != null) {
				put.addHeader("Origin", origin);
			}
			MockHttpServletResponse response = new MockHttpServletResponse();
			MockFilterChain chain = new MockFilterChain();

			filter.doFilter(put, response, chain);

			assertThat(response.getStatus()).as(String.valueOf(origin)).isEqualTo(403);
			assertThat(chain.getRequest()).isNull();
			SecurityContextHolder.clearContext();
		}

		MockHttpServletRequest fromApp = withSession(request("PUT", ownProfile, null), session);
		fromApp.addHeader("Origin", APP_ORIGIN);
		MockFilterChain allowed = new MockFilterChain();
		filter.doFilter(fromApp, new MockHttpServletResponse(), allowed);
		assertThat(allowed.getRequest()).isNotNull();

		MockFilterChain read = new MockFilterChain();
		filter.doFilter(withSession(request("GET", ownProfile, null), session), new MockHttpServletResponse(), read);
		assertThat(read.getRequest()).as("a read needs no Origin").isNotNull();
	}

	@Test
	void signingOutGoesThroughEvenWithADeadCookie() throws Exception {
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(withSession(request("DELETE", "/api/auth/session", null), "expired-or-forged"),
				new MockHttpServletResponse(), chain);

		assertThat(chain.getRequest()).isNotNull();
		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
	}

	@Test
	void withoutASigningKeyTheCookieIsIgnored() throws Exception {
		FirebaseBearerFilter tokensOnly = new FirebaseBearerFilter(firebaseTokenVerifier, appUserRepository);
		MockFilterChain chain = new MockFilterChain();

		tokensOnly.doFilter(withSession(request("/api/auth/me", null), sessions.issue(USER_ID, Instant.now())),
				new MockHttpServletResponse(), chain);

		assertThat(chain.getRequest()).isNotNull();
		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
	}

	// --- The office-hours session from an LTI launch. ---

	@Test
	void anOfficeHoursSessionReachesItsOwnOfficeHoursOnly() throws Exception {
		String token = sessions.issueOfficeHours(USER_ID);
		for (String own : new String[] { "/api/office-hours/session",
				"/api/office-hours/users/" + USER_ID + "/availability" }) {
			MockFilterChain chain = new MockFilterChain();
			filter.doFilter(withOfficeHours(request(own, null), token), new MockHttpServletResponse(), chain);
			assertThat(chain.getRequest()).as(own).isNotNull();
			assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal())
					.isEqualTo(new OfficeHoursPrincipal(USER_ID));
			SecurityContextHolder.clearContext();
		}

		MockHttpServletResponse other = new MockHttpServletResponse();
		filter.doFilter(withOfficeHours(request("/api/office-hours/users/" + OTHER_USER_ID + "/availability", null),
				token), other, new MockFilterChain());
		assertThat(other.getStatus()).isEqualTo(403);

		// Anywhere else it is not a sign-in at all.
		MockFilterChain elsewhere = new MockFilterChain();
		filter.doFilter(withOfficeHours(request("/api/auth/me", null), token), new MockHttpServletResponse(),
				elsewhere);
		assertThat(elsewhere.getRequest()).isNotNull();
		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
	}

	@Test
	void aMentonSessionIsNoOfficeHoursSessionAndAChangeMustComeFromTheApp() throws Exception {
		MockHttpServletResponse menton = new MockHttpServletResponse();
		MockFilterChain mentonChain = new MockFilterChain();
		filter.doFilter(withOfficeHours(request("/api/office-hours/session", null), sessions.issue(USER_ID,
				Instant.now())), menton, mentonChain);
		assertSignedOutWithCleared(menton, mentonChain, SessionTokenService.OFFICE_HOURS_COOKIE_NAME);

		MockHttpServletRequest put = withOfficeHours(request("PUT", "/api/office-hours/users/" + USER_ID
				+ "/availability", null), sessions.issueOfficeHours(USER_ID));
		put.addHeader("Origin", "https://evil.example");
		MockHttpServletResponse crossSite = new MockHttpServletResponse();
		filter.doFilter(put, crossSite, new MockFilterChain());
		assertThat(crossSite.getStatus()).isEqualTo(403);
	}

	@Test
	void anOfficeHoursSessionEndsWhenItsPersonIsGone() throws Exception {
		when(officeHoursUsers.existsById(OTHER_USER_ID)).thenReturn(false);
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(withOfficeHours(request("/api/office-hours/users/" + OTHER_USER_ID + "/availability", null),
				sessions.issueOfficeHours(OTHER_USER_ID)), response, chain);

		assertSignedOutWithCleared(response, chain, SessionTokenService.OFFICE_HOURS_COOKIE_NAME);
	}

	/** Passed on unauthenticated, for the security chain to decide, with the dead cookie cleared. */
	private static void assertSignedOutWithCleared(MockHttpServletResponse response, MockFilterChain chain,
			String cookie) {
		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(chain.getRequest()).isNotNull();
		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
		assertThat(response.getHeader("Set-Cookie")).startsWith(cookie + "=;").contains("Max-Age=0");
	}

	private static MockHttpServletRequest withOfficeHours(MockHttpServletRequest request, String token) {
		request.setCookies(new Cookie(SessionTokenService.OFFICE_HOURS_COOKIE_NAME, token));
		return request;
	}

	private static MockHttpServletRequest withSession(MockHttpServletRequest request, String token) {
		request.setCookies(new Cookie(SessionTokenService.COOKIE_NAME, token));
		return request;
	}

	private static MockHttpServletRequest request(String uri, String authorization) {
		return request("GET", uri, authorization);
	}

	private static MockHttpServletRequest request(String method, String uri, String authorization) {
		MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
		request.setRequestURI(uri);
		if (authorization != null) {
			request.addHeader("Authorization", authorization);
		}
		return request;
	}

	private static AppUser mentor(UserAccountStatus status) {
		AppUser mentor = user(status);
		mentor.setRole(UserRole.MENTOR);
		return mentor;
	}

	private static AppUser user(UserAccountStatus status) {
		AppUser user = new AppUser();
		user.setId(USER_ID);
		user.setEmail("ayse@startup.com");
		user.setFullName("Ayşe Demir");
		user.setRole(UserRole.MENTEE);
		user.setStatus(status);
		user.setFirebaseUid("uid-1");
		return user;
	}
}
