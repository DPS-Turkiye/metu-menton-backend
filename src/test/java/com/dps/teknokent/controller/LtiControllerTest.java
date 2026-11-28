package com.dps.teknokent.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.OfficeHoursRole;
import com.dps.teknokent.dto.requests.LtiLaunchRequest;
import com.dps.teknokent.dto.requests.LtiLoginRequest;
import com.dps.teknokent.dto.responses.LtiLaunchResponse;
import com.dps.teknokent.dto.responses.LtiLoginResponse;
import com.dps.teknokent.dto.responses.OfficeHoursAvailabilityResponse;
import com.dps.teknokent.dto.responses.OfficeHoursCourseResponse;
import com.dps.teknokent.dto.responses.OfficeHoursSessionResponse;
import com.dps.teknokent.security.LtiToolKeys;
import com.dps.teknokent.security.OfficeHoursPrincipal;
import com.dps.teknokent.security.SessionTokenService;
import com.dps.teknokent.service.LtiLaunchService;
import com.dps.teknokent.service.OfficeHoursAvailabilityService;
import com.dps.teknokent.service.OfficeHoursBookingService;
import com.dps.teknokent.service.OfficeHoursCourseService;

import jakarta.servlet.http.Cookie;

@WebMvcTest({ LtiController.class, OfficeHoursController.class })
@Import({ SecurityConfig.class, LtiControllerTest.Sessions.class })
// These endpoints belong to the ODTÜ deployment; the Teknokent default answers them with a 404.
@TestPropertySource(properties = "app.edition=ODTU")
class LtiControllerTest {

	private static final UUID USER_ID = UUID.fromString("00000000-0000-0000-0000-00000000c001");
	private static final UUID COURSE_ID = UUID.fromString("00000000-0000-0000-0000-00000000c002");

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private LtiLaunchService launchService;
	@MockitoBean
	private LtiToolKeys toolKeys;
	@MockitoBean
	private OfficeHoursCourseService courseService;
	@MockitoBean
	private OfficeHoursAvailabilityService availabilityService;
	@MockitoBean
	private OfficeHoursBookingService bookingService;

	@Autowired
	private SessionTokenService sessions;

	@TestConfiguration
	static class Sessions {
		@Bean
		SessionTokenService sessionTokenService() {
			return new SessionTokenService("a-test-signing-key-of-at-least-32-bytes!", Duration.ofHours(12),
					Clock.systemUTC());
		}
	}

	/** An office-hours person on their LTI launch's session. */
	private static RequestPostProcessor officeHours(UUID userId) {
		return authentication(new UsernamePasswordAuthenticationToken(new OfficeHoursPrincipal(userId), null,
				List.of(new SimpleGrantedAuthority("ROLE_OFFICE_HOURS"))));
	}

	/** A Menton account signed in with Firebase, which must not reach office-hours data. */
	private static UsernamePasswordAuthenticationToken mentonMentee() {
		return new UsernamePasswordAuthenticationToken("someone", null,
				List.of(new SimpleGrantedAuthority("ROLE_MENTEE")));
	}

	/** The browser that started the launch, holding its state. */
	private static Cookie startedHere(String state) {
		return new Cookie(LtiController.STATE_COOKIE, state);
	}

	@Test
	void sendsTheBrowserOnToMoodlesAuthorizationForALoginInitiation() throws Exception {
		when(launchService.startLogin(any())).thenReturn(new LtiLoginResponse("http://moodle/auth?state=s", "s"));

		String cookie = mockMvc.perform(get("/api/lti/login").param("iss", "http://moodle").param("login_hint", "2")
				.param("target_link_uri", "http://x").param("lti_message_hint", "m").param("client_id", "c")
				.param("lti_deployment_id", "d"))
				.andExpect(status().isFound())
				.andExpect(header().string("Location", "http://moodle/auth?state=s"))
				.andReturn().getResponse().getHeader("Set-Cookie");
		mockMvc.perform(post("/api/lti/login").contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("iss", "http://moodle").param("login_hint", "2").param("target_link_uri", "http://x"))
				.andExpect(status().isFound());

		// The launch comes back inside Moodle's iframe, where only a SameSite=None, partitioned cookie is sent.
		assertThat(cookie).startsWith(LtiController.STATE_COOKIE + "=s;")
				.contains("HttpOnly", "Secure", "SameSite=None", "Partitioned", "Path=/", "Max-Age=600");

		verify(launchService).startLogin(new LtiLoginRequest("http://moodle", "2", "http://x", "m", "c", "d"));
	}

	@Test
	void namesTheFieldsAMisconfiguredMoodleLeftOut() throws Exception {
		mockMvc.perform(get("/api/lti/login").param("target_link_uri", "http://x"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Missing LTI fields: iss, login_hint"));
		mockMvc.perform(post("/api/lti/launch").contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("state", "s").cookie(startedHere("s")))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Missing LTI fields: id_token"))
				.andExpect(onlyClearsTheState());
		verifyNoInteractions(launchService);
	}

	@Test
	void aLaunchOpensTheOfficeHoursSessionAndShowsTheCourse() throws Exception {
		when(launchService.completeLaunch(new LtiLaunchRequest("t", "s"))).thenReturn(new LtiLaunchResponse(USER_ID,
				"Ayşe Yılmaz", COURSE_ID, "Introduction to Computing", OfficeHoursRole.STUDENT));

		List<String> cookies = mockMvc.perform(post("/api/lti/launch")
				.contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("id_token", "t").param("state", "s").cookie(startedHere("s")))
				.andExpect(status().isSeeOther())
				.andExpect(header().string("Location", "https://menton.com.tr/office-hours/courses/" + COURSE_ID))
				.andReturn().getResponse().getHeaders("Set-Cookie");

		assertThat(cookies).hasSize(2);
		assertCleared(cookies.get(1));
		String cookie = cookies.get(0);

		assertThat(cookie).startsWith(SessionTokenService.OFFICE_HOURS_COOKIE_NAME + "=")
				.contains("HttpOnly", "Secure", "SameSite=None", "Partitioned", "Path=/", "Max-Age=28800");
		String token = cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
		assertThat(sessions.verifyOfficeHours(token)).contains(USER_ID);
		assertThat(sessions.verify(token)).as("never a Menton session").isEmpty();
	}

	@Test
	void aRefusedLaunchLandsOnTheErrorPageWithItsReason() throws Exception {
		when(launchService.completeLaunch(any()))
				.thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "no role"))
				.thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "bad token"))
				.thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "off"));

		for (String reason : List.of("no-role", "rejected", "unavailable")) {
			mockMvc.perform(post("/api/lti/launch").contentType(MediaType.APPLICATION_FORM_URLENCODED)
					.param("id_token", "t").param("state", "s").cookie(startedHere("s")))
					.andExpect(status().isSeeOther())
					.andExpect(header().string("Location",
							"https://menton.com.tr/office-hours/launch-error?reason=" + reason))
					.andExpect(onlyClearsTheState());
		}
	}

	// A launch form from someone else's login must not open their office-hours session in this browser.
	@Test
	void aLaunchFromABrowserThatDidNotStartItIsRejected() throws Exception {
		for (Cookie[] cookies : List.of(new Cookie[] { startedHere("another-state") }, new Cookie[0])) {
			MockHttpServletRequestBuilder launch = post("/api/lti/launch")
					.contentType(MediaType.APPLICATION_FORM_URLENCODED)
					.param("id_token", "t").param("state", "s");
			if (cookies.length > 0) {
				launch.cookie(cookies);
			}
			mockMvc.perform(launch)
					.andExpect(status().isSeeOther())
					.andExpect(header().string("Location",
							"https://menton.com.tr/office-hours/launch-error?reason=rejected"))
					.andExpect(onlyClearsTheState());
		}
		verifyNoInteractions(launchService);
	}

	/** The state works once: whatever the outcome, the launch clears it and sets no other cookie. */
	private static ResultMatcher onlyClearsTheState() {
		return result -> assertThat(result.getResponse().getHeaders("Set-Cookie"))
				.singleElement().satisfies(LtiControllerTest::assertCleared);
	}

	private static void assertCleared(String cookie) {
		assertThat(cookie).startsWith(LtiController.STATE_COOKIE + "=;")
				.contains("Max-Age=0", "Secure", "SameSite=None", "Partitioned", "Path=/");
	}

	@Test
	void keepsOfficeHoursAwayFromMentonAccountsAndOtherPeople() throws Exception {
		mockMvc.perform(get("/api/office-hours/users/{userId}/courses/{courseId}", USER_ID, COURSE_ID)
				.with(authentication(mentonMentee())))
				.andExpect(status().isForbidden());
		mockMvc.perform(get("/api/office-hours/users/{userId}/courses/{courseId}", USER_ID, COURSE_ID)
				.with(officeHours(UUID.randomUUID())))
				.andExpect(status().isForbidden());
		mockMvc.perform(get("/api/office-hours/users/{userId}/availability", USER_ID))
				.andExpect(status().isUnauthorized());
		verifyNoInteractions(courseService, availabilityService);
	}

	// A cancel names the person in its path; only that person's own office-hours session may send it.
	@Test
	void cancelsOnlyForThePersonOnTheSession() throws Exception {
		UUID requestId = UUID.randomUUID();
		String cancel = "/api/office-hours/users/{userId}/courses/{courseId}/requests/{requestId}/cancel";

		mockMvc.perform(post(cancel, USER_ID, COURSE_ID, requestId).with(officeHours(UUID.randomUUID()))
				.contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isForbidden());
		mockMvc.perform(post(cancel, USER_ID, COURSE_ID, requestId).with(authentication(mentonMentee()))
				.contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isForbidden());
		verifyNoInteractions(bookingService);

		mockMvc.perform(post(cancel, USER_ID, COURSE_ID, requestId).with(officeHours(USER_ID))
				.contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isOk());
		verify(bookingService).cancel(eq(USER_ID), eq(COURSE_ID), eq(requestId), any());
	}

	@Test
	void tellsTheSessionWhoItIs() throws Exception {
		when(courseService.session(USER_ID)).thenReturn(new OfficeHoursSessionResponse(USER_ID, "Ayşe Yılmaz"));

		mockMvc.perform(get("/api/office-hours/session").with(officeHours(USER_ID)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.userId").value(USER_ID.toString()))
				.andExpect(jsonPath("$.fullName").value("Ayşe Yılmaz"));
	}

	@Test
	void servesTheToolKeySetToAnyone() throws Exception {
		when(toolKeys.publicKeySet()).thenReturn(Map.of("keys", List.of(Map.of("kty", "RSA", "kid", "k1"))));

		mockMvc.perform(get("/api/lti/jwks"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.keys[0].kid").value("k1"));
	}

	@Test
	void showsACourseToOneOfItsPeople() throws Exception {
		when(courseService.courseFor(USER_ID, COURSE_ID)).thenReturn(new OfficeHoursCourseResponse(COURSE_ID,
				"Introduction to Computing", "CENG 101", OfficeHoursRole.INSTRUCTOR, "Prof. Ali Kaya"));

		mockMvc.perform(get("/api/office-hours/users/{userId}/courses/{courseId}", USER_ID, COURSE_ID)
				.with(officeHours(USER_ID)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.title").value("Introduction to Computing"))
				.andExpect(jsonPath("$.role").value("INSTRUCTOR"));
	}

	@Test
	void readsAndSavesAnAcademicsOfficeHours() throws Exception {
		OfficeHoursAvailabilityResponse saved = new OfficeHoursAvailabilityResponse(List.of(
				new OfficeHoursAvailabilityResponse.Rule(UUID.randomUUID(), DayOfWeek.TUESDAY, LocalTime.of(14, 0),
						LocalTime.of(16, 0), 30)),
				List.of(), null, 45, 15, List.of());
		when(availabilityService.find(USER_ID)).thenReturn(saved);
		when(availabilityService.update(eq(USER_ID), any())).thenReturn(saved);

		mockMvc.perform(get("/api/office-hours/users/{userId}/availability", USER_ID)
				.with(officeHours(USER_ID)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.rules[0].dayOfWeek").value("TUESDAY"))
				.andExpect(jsonPath("$.rules[0].slotMinutes").value(30));
		mockMvc.perform(put("/api/office-hours/users/{userId}/availability", USER_ID)
				.with(officeHours(USER_ID))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"rules":[{"dayOfWeek":"TUESDAY","startTime":"14:00","endTime":"16:00","slotMinutes":30}],
						 "exceptions":[],"defaultMeetingDurationMinutes":45,"meetingBufferMinutes":15}
						"""))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.defaultMeetingDurationMinutes").value(45));
	}

	@Test
	void refusesOfficeHoursOutsideTheLimits() throws Exception {
		mockMvc.perform(put("/api/office-hours/users/{userId}/availability", USER_ID)
				.with(officeHours(USER_ID))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"rules":[],"exceptions":[],"defaultMeetingDurationMinutes":5,"meetingBufferMinutes":15}
						"""))
				.andExpect(status().isBadRequest());
		verifyNoInteractions(availabilityService);
	}

	@Test
	void sendsAStudentsRequestToTheBookingService() throws Exception {
		mockMvc.perform(post("/api/office-hours/users/{userId}/courses/{courseId}/requests", USER_ID, COURSE_ID)
				.with(officeHours(USER_ID))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"instructorId":"%s","topic":"Ödev 2","preferredSlots":["2026-11-24T14:00"]}
						""".formatted(USER_ID)))
				.andExpect(status().isCreated());
		verify(bookingService).create(eq(USER_ID), eq(COURSE_ID), any());
	}

	@Test
	void refusesMoreThanThreeTimesOrABadTime() throws Exception {
		mockMvc.perform(post("/api/office-hours/users/{userId}/courses/{courseId}/requests", USER_ID, COURSE_ID)
				.with(officeHours(USER_ID))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"instructorId":"%s","topic":"Ödev","preferredSlots":
						 ["2026-11-24T14:00","2026-11-24T15:00","2026-11-24T16:00","2026-11-24T17:00"]}
						""".formatted(USER_ID)))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/office-hours/users/{userId}/courses/{courseId}/requests", USER_ID, COURSE_ID)
				.with(officeHours(USER_ID))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"instructorId":"%s","topic":"Ödev","preferredSlots":["yarın 14:00"]}
						""".formatted(USER_ID)))
				.andExpect(status().isBadRequest());
		verifyNoInteractions(bookingService);
	}

	@Test
	void passesTheAcademicsDecisionOn() throws Exception {
		UUID requestId = UUID.randomUUID();

		mockMvc.perform(post("/api/office-hours/users/{userId}/courses/{courseId}/requests/{requestId}/decision",
				USER_ID, COURSE_ID, requestId)
				.with(officeHours(USER_ID))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"status\":\"ACCEPTED\",\"slot\":\"2026-11-24T14:00\"}"))
				.andExpect(status().isOk());
		verify(bookingService).decide(eq(USER_ID), eq(COURSE_ID), eq(requestId), any());
	}
}
