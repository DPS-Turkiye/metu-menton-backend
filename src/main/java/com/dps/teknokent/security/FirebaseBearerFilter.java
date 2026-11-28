package com.dps.teknokent.security;

import java.io.IOException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.security.institution.InstitutionLoginUids;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Who is calling, from one of two places: a Firebase ID token in the Authorization header, or the session cookie
 * the backend itself issued in exchange for one ({@link SessionTokenService}). Either way the account is looked up
 * here and the caller is that account; nothing in the request can name someone else.
 */
public class FirebaseBearerFilter extends OncePerRequestFilter {

	private static final String BEARER_PREFIX = "Bearer ";
	/** Trading a Firebase token for the session cookie, and ending it. */
	private static final String SESSION_PATH = "/api/auth/session";
	private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
	/** Office hours for people who came from Moodle: the LTI launch's own session, never a Menton account. */
	private static final String OFFICE_HOURS_USERS_PREFIX = "/api/office-hours/users/";
	private static final String OFFICE_HOURS_SESSION_PATH = "/api/office-hours/session";
	private static final String REGISTER_PATH_PREFIX = "/api/auth/register";
	private static final String ONBOARDING_PATH_PREFIX = "/api/onboarding/";
	private static final String STATUS_PATH = "/api/auth/me";
	private static final String LANGUAGE_PATH = "/api/auth/me/language";
	private static final String MENTOR_PROFILE_PATH_PREFIX = "/api/mentors/";
	private static final String AVAILABILITY_SETTINGS_SUFFIX = "/availability-settings";
	private static final String USER_PROFILE_PATH_PREFIX = "/api/users/";
	private static final String PROFILE_PARSE_PREVIEW_PATH = "/api/profile-analyses/preview";

	private final FirebaseTokenVerifier firebaseTokenVerifier;
	private final AppUserRepository appUserRepository;
	private final SessionTokenService sessions;
	/** The frontend's origins; a state-changing call on the session cookie must come from one of them. */
	private final Set<String> allowedOrigins;
	/** Whether the office-hours person a session names is still there; a removed person's session is over. */
	private final Predicate<UUID> officeHoursPersonExists;
	/**
	 * Where the caller is kept for the rest of the request, as Spring's own authentication filters do. This filter
	 * skips the error dispatch, so without it an unhandled exception's error page would run anonymous and answer
	 * 401, which the frontend reads as "signed out".
	 */
	private final SecurityContextRepository contextRepository = new RequestAttributeSecurityContextRepository();

	public FirebaseBearerFilter(FirebaseTokenVerifier firebaseTokenVerifier, AppUserRepository appUserRepository,
			SessionTokenService sessions, Collection<String> allowedOrigins, Predicate<UUID> officeHoursPersonExists) {
		this.firebaseTokenVerifier = firebaseTokenVerifier;
		this.appUserRepository = appUserRepository;
		this.sessions = sessions;
		this.allowedOrigins = Set.copyOf(allowedOrigins);
		this.officeHoursPersonExists = officeHoursPersonExists;
	}

	/** Firebase tokens only, no session cookie. */
	public FirebaseBearerFilter(FirebaseTokenVerifier firebaseTokenVerifier, AppUserRepository appUserRepository) {
		this(firebaseTokenVerifier, appUserRepository, SessionTokenService.disabled(), List.of(), person -> false);
	}

	@Override
	protected void doFilterInternal(
			HttpServletRequest request,
			HttpServletResponse response,
			FilterChain filterChain) throws ServletException, IOException {
		String header = request.getHeader(HttpHeaders.AUTHORIZATION);
		if (header == null || !header.startsWith(BEARER_PREFIX)) {
			String uri = request.getRequestURI();
			boolean officeHoursPath = uri.startsWith(OFFICE_HOURS_USERS_PREFIX)
					|| OFFICE_HOURS_SESSION_PATH.equals(uri);
			String officeHours = cookie(request, SessionTokenService.OFFICE_HOURS_COOKIE_NAME);
			String session = cookie(request, SessionTokenService.COOKIE_NAME);
			if (!sessions.enabled()) {
				filterChain.doFilter(request, response);
			} else if (officeHoursPath && officeHours != null) {
				authenticateOfficeHours(request, response, filterChain, officeHours);
			} else if (!officeHoursPath && session != null) {
				authenticateSession(request, response, filterChain, session);
			} else {
				filterChain.doFilter(request, response);
			}
			return;
		}

		if (!firebaseTokenVerifier.enabled()) {
			write(response, HttpServletResponse.SC_UNAUTHORIZED, "Firebase authentication is not configured");
			return;
		}

		Optional<FirebaseIdentity> identity;
		try {
			identity = firebaseTokenVerifier.verify(header.substring(BEARER_PREFIX.length()).trim());
		} catch (FirebaseUnavailableException exception) {
			// A 401 would read as "signed out" or "not registered" to the frontend.
			write(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Firebase is unavailable");
			return;
		}
		if (identity.isEmpty()) {
			write(response, HttpServletResponse.SC_UNAUTHORIZED, "Invalid Firebase token");
			return;
		}

		if (isPreAccountPath(request.getRequestURI())) {
			// No account is needed here, but one this login already has must not be a way around "end all
			// sign-ins" or a deletion.
			Optional<AppUser> existing = appUserRepository.findByFirebaseUid(identity.get().uid());
			if (existing.isPresent() && (existing.get().getStatus() == UserAccountStatus.DELETED
					|| signInsEndedSince(existing.get(), identity.get().signedInAt()))) {
				write(response, HttpServletResponse.SC_UNAUTHORIZED, "This sign-in has been ended");
				return;
			}
			authenticate(request, response, identity.get(), List.of(new SimpleGrantedAuthority("ROLE_REGISTERING")));
			filterChain.doFilter(request, response);
			return;
		}

		// A deleted account's tombstone has no uid and a placeholder address, so neither lookup finds it; the
		// filter keeps that true even if a row were ever left half-erased.
		Optional<AppUser> account = appUserRepository.findByFirebaseUid(identity.get().uid())
				.or(() -> findClaimableByEmail(identity.get()))
				.filter(user -> user.getStatus() != UserAccountStatus.DELETED);
		if (account.isEmpty()) {
			if (isProfileParsePreview(request)) {
				// Firebase lets anyone make e-mail/password logins at will, so a token alone would buy unlimited
				// OCR and paid AI parses, one budget per throwaway login. The sign-up page verifies the address
				// before its CV step, and registering needs a verified address anyway.
				if (!identity.get().emailVerified()) {
					write(response, HttpServletResponse.SC_FORBIDDEN, "Verify your e-mail address first");
					return;
				}
				authenticate(request, response, identity.get(),
						List.of(new SimpleGrantedAuthority("ROLE_REGISTERING")));
				filterChain.doFilter(request, response);
				return;
			}
			write(response, HttpServletResponse.SC_UNAUTHORIZED, "This account has not completed registration");
			return;
		}

		AppUser user = account.get();
		Instant signedInAt = identity.get().signedInAt();
		if (signInsEndedSince(user, signedInAt)) {
			write(response, HttpServletResponse.SC_UNAUTHORIZED, "This sign-in has been ended");
			return;
		}
		if (!admitted(request, response, user)) {
			return;
		}
		// A login deleted and created again in Firebase gets a new uid; the row was matched by email above.
		if (!identity.get().uid().equals(user.getFirebaseUid())) {
			user.setFirebaseUid(identity.get().uid());
			appUserRepository.save(user);
		}
		signIn(request, response, filterChain, user, signedInAt);
	}

	/**
	 * The session cookie: the backend's own signed token, issued at {@link #SESSION_PATH} in exchange for a
	 * Firebase sign-in. A bad, expired or ended one is cleared and the request goes on signed out: a public path
	 * (finishing an institution sign-in, say) still works, and anything else gets the entry point's 401, which
	 * the frontend reads as "start a session". On the way out (DELETE {@link #SESSION_PATH}) the sign-out
	 * clears it itself.
	 */
	private void authenticateSession(HttpServletRequest request, HttpServletResponse response,
			FilterChain filterChain, String token) throws IOException, ServletException {
		boolean signingOut = "DELETE".equalsIgnoreCase(request.getMethod())
				&& SESSION_PATH.equals(request.getRequestURI());
		Optional<SessionTokenService.SessionClaims> claims = sessions.verify(token);
		Optional<AppUser> account = claims
				.flatMap(session -> appUserRepository.findById(session.userId()))
				.filter(user -> user.getStatus() != UserAccountStatus.DELETED);
		if (claims.isEmpty() || account.isEmpty()
				|| signInsEndedSince(account.get(), claims.get().signedInAt())) {
			if (!signingOut) {
				response.addHeader(HttpHeaders.SET_COOKIE, SessionTokenService.clearedCookie().toString());
			}
			filterChain.doFilter(request, response);
			return;
		}
		if (!fromTheApp(request, response)) {
			return;
		}
		AppUser user = account.get();
		if (!admitted(request, response, user)) {
			return;
		}
		signIn(request, response, filterChain, user, claims.get().signedInAt());
	}

	/**
	 * The office-hours session from an LTI launch. It reaches the office-hours endpoints of the person it names and
	 * nothing else, and stands for an office-hours person, not a Menton account. A bad or expired one, or one whose
	 * person is gone, is cleared and the request goes on signed out, as for the Menton session.
	 */
	private void authenticateOfficeHours(HttpServletRequest request, HttpServletResponse response,
			FilterChain filterChain, String token) throws IOException, ServletException {
		Optional<UUID> person = sessions.verifyOfficeHours(token).filter(officeHoursPersonExists);
		if (person.isEmpty()) {
			response.addHeader(HttpHeaders.SET_COOKIE, SessionTokenService.clearedOfficeHoursCookie().toString());
			filterChain.doFilter(request, response);
			return;
		}
		String uri = request.getRequestURI();
		String own = OFFICE_HOURS_USERS_PREFIX + person.get();
		if (!OFFICE_HOURS_SESSION_PATH.equals(uri) && !own.equals(uri) && !uri.startsWith(own + "/")) {
			write(response, HttpServletResponse.SC_FORBIDDEN, "This is not your office-hours session");
			return;
		}
		if (!fromTheApp(request, response)) {
			return;
		}
		authenticate(request, response, new OfficeHoursPrincipal(person.get()),
				List.of(new SimpleGrantedAuthority("ROLE_OFFICE_HOURS")));
		filterChain.doFilter(request, response);
	}

	/**
	 * A session cookie goes with every request to this host, whoever's page started it. SameSite keeps most other
	 * sites out; this keeps out the rest (and the sibling *.menton.com.tr hosts that count as the same site) for
	 * anything that changes state.
	 */
	private boolean fromTheApp(HttpServletRequest request, HttpServletResponse response) throws IOException {
		if (SAFE_METHODS.contains(request.getMethod().toUpperCase(Locale.ROOT))
				|| allowedOrigins.contains(String.valueOf(request.getHeader(HttpHeaders.ORIGIN)))) {
			return true;
		}
		write(response, HttpServletResponse.SC_FORBIDDEN, "This request did not come from the app");
		return false;
	}

	private static @Nullable String cookie(HttpServletRequest request, String name) {
		Cookie[] cookies = request.getCookies();
		if (cookies == null) {
			return null;
		}
		for (Cookie cookie : cookies) {
			if (name.equals(cookie.getName())) {
				return cookie.getValue();
			}
		}
		return null;
	}

	/**
	 * "End all sign-ins" (or deleting the account) stamps the time; any sign-in from before it is over, the
	 * Firebase token and the session cookie alike. A sign-in that does not say when it happened counts as old.
	 */
	private static boolean signInsEndedSince(AppUser user, @Nullable Instant signedInAt) {
		Instant endedAt = user.getSignInsRevokedAt();
		return endedAt != null && (signedInAt == null || !signedInAt.isAfter(endedAt));
	}

	/** An account still awaiting approval reaches only what onboarding needs; then the path rules apply. */
	private boolean admitted(HttpServletRequest request, HttpServletResponse response, AppUser user)
			throws IOException {
		if (user.getStatus() != UserAccountStatus.APPROVED
				&& !STATUS_PATH.equals(request.getRequestURI())
				&& !LANGUAGE_PATH.equals(request.getRequestURI())
				&& !isDocumentAccess(request)
				&& !isProfileParsePreview(request)
				&& !isOwnMentorProfileUpdate(request, user)
				&& !isOwnUserProfileUpdate(request, user)) {
			write(response, HttpServletResponse.SC_FORBIDDEN, "This account is awaiting approval");
			return false;
		}
		return true;
	}

	private void signIn(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain,
			AppUser user, @Nullable Instant signedInAt) throws IOException, ServletException {
		Set<UserRole> permissions = user.activePermissions();
		AppUserPrincipal principal = new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), permissions, user.getStatus(), user.getFirebaseUid(),
				signedInAt);
		authenticate(request, response, principal, permissions.stream()
				.<GrantedAuthority>map(permission -> new SimpleGrantedAuthority("ROLE_" + permission.name()))
				.toList());
		filterChain.doFilter(request, response);
	}

	/**
	 * Linking a login to a row by email (and, below, re-binding the row to it) hands the row to whoever holds
	 * that address, so the address must be verified: Firebase lets anyone create an unverified login for an
	 * address that has none yet. Admins and coordinators are never claimed this way; their rows are seeded
	 * or created by an admin already linked to their uid.
	 */
	private Optional<AppUser> findClaimableByEmail(FirebaseIdentity identity) {
		// An OTG or CAS login reaches a row only through InstitutionLoginService, which checks which person the row
		// is bound to; claiming by address here would skip that check.
		if (!identity.emailVerified() || InstitutionLoginUids.boundByLoginOnly(identity.uid())) {
			return Optional.empty();
		}
		return appUserRepository.findByEmailIgnoreCase(identity.email()).filter(FirebaseBearerFilter::claimableByEmail);
	}

	private static boolean claimableByEmail(AppUser user) {
		return !user.has(UserRole.ADMIN) && !user.has(UserRole.COORDINATOR);
	}

	/**
	 * A mentor is PENDING for the whole of onboarding, so the profile it produces
	 * could not otherwise be saved. Deliberately narrow: a PUT to this mentor's own
	 * profile path and nothing else. Unapproved mentors stay out of listings and
	 * matching regardless, because MentorProfileService filters to APPROVED.
	 */
	private static boolean isOwnMentorProfileUpdate(HttpServletRequest request, AppUser user) {
		if (!"PUT".equalsIgnoreCase(request.getMethod()) || !user.has(UserRole.MENTOR)) {
			return false;
		}
		String ownProfile = MENTOR_PROFILE_PATH_PREFIX + user.getId();
		String uri = request.getRequestURI();
		return ownProfile.equals(uri) || (ownProfile + AVAILABILITY_SETTINGS_SUFFIX).equals(uri);
	}

	/**
	 * The onboarding wizard reads and saves the person's own name, LinkedIn and
	 * contact preferences while PENDING; reading first keeps what the form does not ask.
	 */
	private static boolean isOwnUserProfileUpdate(HttpServletRequest request, AppUser user) {
		String method = request.getMethod();
		return ("PUT".equalsIgnoreCase(method) || "GET".equalsIgnoreCase(method))
				&& (USER_PROFILE_PATH_PREFIX + user.getId() + "/profile").equals(request.getRequestURI());
	}

	/**
	 * Founder onboarding runs after Firebase signup and before {@code app_user}
	 * exists, so these paths need no account — same carve-out as
	 * {@code /api/auth/register}.
	 */
	private static boolean isPreAccountPath(String uri) {
		return uri.startsWith(REGISTER_PATH_PREFIX) || uri.startsWith(ONBOARDING_PATH_PREFIX);
	}

	/**
	 * A founder is PENDING for the whole of signup, so both uploading a document
	 * and listing what is already stored (to survive a resumed session) must work
	 * before approval.
	 */
	private static boolean isDocumentAccess(HttpServletRequest request) {
		return ("POST".equalsIgnoreCase(request.getMethod()) || "GET".equalsIgnoreCase(request.getMethod()))
				&& "/api/documents".equals(request.getRequestURI());
	}

	/**
	 * The signup CV step parses a file before the applicant has an account at
	 * all, and again while they are PENDING, so a token with a verified address has to open it.
	 * Safe to widen this far because the endpoint persists nothing — no stored
	 * document, no profile_analysis row — so there is no organization to scope
	 * and nothing to leak between startups. It is not public, because it runs
	 * OCR and an LLM call and an open endpoint would be a cost and abuse route.
	 * The signup wizards upload the CV first and parse it by id, so the
	 * /documents/{id} form is included; it reads only the caller's own CV.
	 */
	private static boolean isProfileParsePreview(HttpServletRequest request) {
		String uri = request.getRequestURI();
		return "POST".equalsIgnoreCase(request.getMethod())
				&& (PROFILE_PARSE_PREVIEW_PATH.equals(uri)
						|| uri.startsWith(PROFILE_PARSE_PREVIEW_PATH + "/documents/"));
	}

	private void authenticate(HttpServletRequest request, HttpServletResponse response, Object principal,
			List<GrantedAuthority> authorities) {
		SecurityContextHolder.getContext().setAuthentication(
				UsernamePasswordAuthenticationToken.authenticated(principal, "firebase", authorities));
		contextRepository.saveContext(SecurityContextHolder.getContext(), request, response);
	}

	private static void write(HttpServletResponse response, int status, String message) throws IOException {
		response.setStatus(status);
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.setCharacterEncoding("UTF-8");
		response.getWriter().write("{\"message\":\"%s\"}".formatted(message));
	}
}
