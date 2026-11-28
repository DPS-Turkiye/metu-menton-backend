package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.dto.responses.OfficeHoursCalendarFeedResponse;
import com.dps.teknokent.security.OfficeHoursPrincipal;
import com.dps.teknokent.service.OfficeHoursCalendarFeedService;

@WebMvcTest(OfficeHoursCalendarFeedController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = { "app.edition=ODTU", "app.office-hours.calendar-feed.enabled=true" })
class OfficeHoursCalendarFeedControllerTest {

	private static final UUID USER_ID = UUID.fromString("00000000-0000-0000-0000-00000000f101");
	private static final UUID COURSE_ID = UUID.fromString("00000000-0000-0000-0000-00000000f102");
	private static final String TOKEN = "b".repeat(43);

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private OfficeHoursCalendarFeedService feedService;

	private static RequestPostProcessor officeHoursSession(UUID userId) {
		return authentication(new UsernamePasswordAuthenticationToken(new OfficeHoursPrincipal(userId), null,
				List.of(new SimpleGrantedAuthority("ROLE_OFFICE_HOURS"))));
	}

	@Test
	void handsThePersonTheirOwnPersonalAndCourseTokens() throws Exception {
		when(feedService.personalFeed(USER_ID)).thenReturn(new OfficeHoursCalendarFeedResponse(TOKEN));
		when(feedService.resetCourseFeed(USER_ID, COURSE_ID)).thenReturn(new OfficeHoursCalendarFeedResponse("new"));

		mockMvc.perform(get("/api/office-hours/users/{userId}/calendar-feed", USER_ID)
				.with(officeHoursSession(USER_ID)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.token").value(TOKEN));
		mockMvc.perform(post("/api/office-hours/users/{userId}/courses/{courseId}/calendar-feed/reset", USER_ID,
				COURSE_ID).with(officeHoursSession(USER_ID)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.token").value("new"));
	}

	// The path names whose links they are; the office-hours session decides who is asking.
	@Test
	void refusesSomeoneElsesLinksToAnOfficeHoursSessionAndEverythingToAnAccountSession() throws Exception {
		UUID someoneElse = UUID.fromString("00000000-0000-0000-0000-00000000f103");
		MockHttpServletRequestBuilder[] routes = {
				get("/api/office-hours/users/{userId}/calendar-feed", USER_ID),
				post("/api/office-hours/users/{userId}/calendar-feed/reset", USER_ID),
				get("/api/office-hours/users/{userId}/courses/{courseId}/calendar-feed", USER_ID, COURSE_ID),
				post("/api/office-hours/users/{userId}/courses/{courseId}/calendar-feed/reset", USER_ID, COURSE_ID) };

		for (MockHttpServletRequestBuilder route : routes) {
			mockMvc.perform(route.with(officeHoursSession(someoneElse))).andExpect(status().isForbidden());
			mockMvc.perform(route.with(signedInAs(USER_ID))).andExpect(status().isForbidden());
		}
		verifyNoInteractions(feedService);
	}

	@Test
	void servesTheFeedAsAnUncachedCalendarInTheLinksLanguage() throws Exception {
		when(feedService.feed(TOKEN, AppLanguage.EN)).thenReturn(Optional.of("BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n"));

		mockMvc.perform(get("/api/office-hours/calendar-feeds/{token}", TOKEN).param("lang", "en"))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith("text/calendar"))
				.andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(content().string("BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n"));
	}

	@Test
	void anyOtherLanguageIsTurkishAndAnUnknownLinkIs404() throws Exception {
		when(feedService.feed(any(), any())).thenReturn(Optional.empty());

		mockMvc.perform(get("/api/office-hours/calendar-feeds/{token}", TOKEN).param("lang", "de"))
				.andExpect(status().isNotFound());
		verify(feedService).feed(TOKEN, AppLanguage.TR);
	}

	// A calendar server fetches the link with no session at all; the token in the link is the proof.
	@Test
	void theFeedNeedsNoSignIn() throws Exception {
		when(feedService.feed(TOKEN, AppLanguage.TR)).thenReturn(Optional.of("BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n"));

		mockMvc.perform(get("/api/office-hours/calendar-feeds/{token}", TOKEN)).andExpect(status().isOk());
	}
}
