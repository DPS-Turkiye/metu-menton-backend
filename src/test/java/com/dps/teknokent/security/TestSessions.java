package com.dps.teknokent.security;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import java.util.List;
import java.util.UUID;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;

/**
 * A MockMvc request signed in as one account, the way FirebaseBearerFilter leaves it for a session cookie or a
 * Firebase token: an {@link AppUserPrincipal} with {@code ROLE_<role>}. That principal is the only caller
 * {@link CurrentActor#resolve} accepts.
 */
public final class TestSessions {

	private TestSessions() {
	}

	public static RequestPostProcessor signedInAs(AppUser user) {
		String firebaseUid = user.getFirebaseUid() == null ? "test-uid" : user.getFirebaseUid();
		return signedIn(new AppUserPrincipal(user.getId(), user.getEmail(), user.getRole(), user.getStatus(),
				firebaseUid));
	}

	public static RequestPostProcessor signedInAs(UUID userId) {
		return signedInAs(userId, UserRole.MENTEE);
	}

	public static RequestPostProcessor signedInAs(UUID userId, UserRole role) {
		return signedIn(new AppUserPrincipal(userId, "signed-in@looply.co", role, UserAccountStatus.APPROVED,
				"test-uid"));
	}

	private static RequestPostProcessor signedIn(AppUserPrincipal principal) {
		return authentication(new UsernamePasswordAuthenticationToken(principal, null,
				List.of(new SimpleGrantedAuthority("ROLE_" + principal.role().name()))));
	}
}
