package com.dps.teknokent.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import tools.jackson.databind.json.JsonMapper;

class OfficeHoursComingSoonFilterTest {

	private static final String ID = UUID.randomUUID().toString();
	private static final JsonMapper JSON = JsonMapper.builder().build();

	@AfterEach
	void clearCaller() {
		SecurityContextHolder.clearContext();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"/api/office-hours",
			"/api/office-hours/me/academicians",
			"/api/office-hours/users/" + "00000000-0000-0000-0000-000000000001" + "/calendar-feed",
			"/api/office-hours/session",
			"/api/coordinator/programs/" + "00000000-0000-0000-0000-000000000002" + "/office-hours/appointments",
			"/api/coordinator/programs/" + "00000000-0000-0000-0000-000000000002" + "/office-hours/students",
			"/api/coordinator/programs/" + "00000000-0000-0000-0000-000000000002" + "/academics" })
	void refusesAnyoneButTheAdminWhileComingSoon(String path) throws Exception {
		signIn("ROLE_COORDINATOR");
		MockHttpServletResponse response = run(false, path);

		assertThat(response.getStatus()).isEqualTo(403);
		assertThat(response.getContentAsString()).contains("\"code\":\"OFFICE_HOURS_COMING_SOON\"");
	}

	@Test
	void refusesAnOfficeHoursLaunchSessionToo() throws Exception {
		signIn("ROLE_OFFICE_HOURS");
		assertThat(run(false, "/api/office-hours/users/" + ID + "/calendar-feed").getStatus()).isEqualTo(403);
	}

	@Test
	void letsTheAdminThrough() throws Exception {
		signIn("ROLE_ADMIN");
		assertPassed(false, "/api/office-hours/me/academicians");
	}

	/** Signed out, the chain answers its own 401, so a lapsed admin session is renewed rather than told "closed". */
	@Test
	void leavesASignedOutCallerToTheChain() throws Exception {
		assertPassed(false, "/api/office-hours/me/academicians");
		SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken("key", "anonymous",
				AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
		assertPassed(false, "/api/office-hours/me/academicians");
	}

	@Test
	void opensEverythingOnceSwitchedOn() throws Exception {
		signIn("ROLE_MENTEE");
		assertPassed(true, "/api/office-hours/me/academicians");
		assertPassed(true, "/api/coordinator/programs/" + ID + "/academics");
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"/api/office-hoursx",
			"/api/coordinator/programs/" + "00000000-0000-0000-0000-000000000002",
			"/api/coordinator/programs/" + "00000000-0000-0000-0000-000000000002" + "/students",
			"/api/admin/academics",
			"/api/peer-mentoring/appointments",
			"/api/lti/jwks" })
	void leavesOtherPathsAlone(String path) throws Exception {
		signIn("ROLE_MENTEE");
		assertPassed(false, path);
	}

	private static void signIn(String role) {
		Authentication caller = new UsernamePasswordAuthenticationToken("someone", null,
				List.of(AuthorityUtils.createAuthorityList(role).getFirst()));
		SecurityContextHolder.getContext().setAuthentication(caller);
	}

	private static MockHttpServletResponse run(boolean enabled, String path) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
		MockHttpServletResponse response = new MockHttpServletResponse();
		new OfficeHoursComingSoonFilter(enabled, JSON).doFilter(request, response, new MockFilterChain());
		return response;
	}

	private static void assertPassed(boolean enabled, String path) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();
		new OfficeHoursComingSoonFilter(enabled, JSON).doFilter(request, response, chain);
		assertThat(chain.getRequest()).as("passed on: %s", path).isSameAs(request);
	}

	@ParameterizedTest
	@ValueSource(strings = { "/api/lti/login", "/api/lti/launch" })
	void closesAMoodleLaunchToEveryoneWhileComingSoon(String path) throws Exception {
		assertThat(run(false, path).getStatus()).as("signed out").isEqualTo(403);
		signIn("ROLE_ADMIN");
		assertThat(run(false, path).getStatus()).as("admin").isEqualTo(403);
		assertPassed(true, path);
	}

	@Test
	void leavesThePublicKeySetOpen() throws Exception {
		assertPassed(false, "/api/lti/jwks");
	}
}
