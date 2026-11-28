package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateMentorAvailabilityRuleRequest;
import com.dps.teknokent.dto.requests.CreateMentorAvailabilitySlotRequest;
import com.dps.teknokent.dto.requests.UpdateMentorProfileRequest;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.dto.responses.MentorRatingResponse;
import com.dps.teknokent.service.MentorProfileService;
import com.dps.teknokent.service.MentorRatingService;

@WebMvcTest(MentorProfileController.class)
@Import(SecurityConfig.class)
class MentorProfileControllerTest {

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private MentorProfileService mentorProfileService;
	@MockitoBean
	private MentorRatingService mentorRatingService;

	@Test
	void requiresAuthentication() throws Exception {
		mockMvc.perform(get("/api/mentors"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void returnsMentorProfiles() throws Exception {
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000002");
		when(mentorProfileService.findReachable(any())).thenReturn(List.of(new MentorProfileResponse(
				mentorId,
				"Dr. Kemal Arslan",
				"kemal.arslan@teknokent.demo",
				"DK",
				"Ürün & Araştırma Direktörü",
				"Trendyol",
				"Bu hafta müsait",
				"~24 saat",
				"Online",
				"Mesajlaşma açık",
				"Yapılandırılmış & Uygulamalı",
				"Çok yüksek",
				"Kullanıcı testi, UX",
				"E-ticaret, SaaS",
				"Seed & MVP",
				List.of("Kullanıcı araştırması"),
				List.of("Kullanıcı testi süreçlerinde deneyimli"),
				List.of())));

		mockMvc.perform(get("/api/mentors").with(signedInAs(UUID.randomUUID())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value(mentorId.toString()))
				.andExpect(jsonPath("$[0].fullName").value("Dr. Kemal Arslan"))
				.andExpect(jsonPath("$[0].specialties[0]").value("Kullanıcı araştırması"));
	}

	private static final String PROFILE_UPDATE = """
			{
			  "professionalTitle": "Ürün Danışmanı",
			  "company": "Looply",
			  "availabilityLabel": "",
			  "responseTimeLabel": "",
			  "meetingMode": "",
			  "communicationPreference": "",
			  "mentoringStyle": "Yapılandırılmış",
			  "fitLabel": "",
			  "experienceLevel": "Kıdemli",
			  "sectorExperience": "SaaS",
			  "startupStages": "Seed",
			  "specialties": []
			}
			""";

	@Test
	void anyoneSignedInCanReadAMentorsRating() throws Exception {
		UUID mentor = UUID.fromString("00000000-0000-0000-0000-000000000701");
		when(mentorRatingService.rating(mentor)).thenReturn(new MentorRatingResponse(4.8, 12, java.util.List.of()));

		mockMvc.perform(get("/api/mentors/{id}/rating", mentor)
				.with(signedInAs(UUID.fromString("00000000-0000-0000-0000-000000000801"), UserRole.MENTOR)))
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
				.andExpect(jsonPath("$.average").value(4.8))
				.andExpect(jsonPath("$.feedbackCount").value(12));
	}

	@Test
	void refusesToEditAnotherMentorsProfile() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000701");
		UUID otherMentor = UUID.fromString("00000000-0000-0000-0000-000000000702");

		mockMvc.perform(put("/api/mentors/{id}", otherMentor)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content(PROFILE_UPDATE))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(mentorProfileService);
	}

	@Test
	void refusesInvalidSchoolsBeforeUpdatingTheProfile() throws Exception {
		UUID mentor = UUID.fromString("00000000-0000-0000-0000-000000000701");
		for (String educations : List.of("[null]", "[{\"school\": \" \"}]")) {
			String request = PROFILE_UPDATE.replace("\"specialties\": []",
					"\"specialties\": [], \"educations\": " + educations);
			mockMvc.perform(put("/api/mentors/{id}", mentor)
					.with(signedInAs(mentor, UserRole.MENTOR))
					.contentType(MediaType.APPLICATION_JSON)
					.content(request))
					.andExpect(status().isBadRequest());
		}
		verifyNoInteractions(mentorProfileService);
	}

	@Test
	void letsAMentorEditTheirOwnProfile() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000701");

		mockMvc.perform(put("/api/mentors/{id}", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content(PROFILE_UPDATE))
				.andExpect(status().isOk());

		verify(mentorProfileService).updateProfile(eq(signedIn), any(UpdateMentorProfileRequest.class));
	}

	private static final String RULE = """
			{"dayOfWeek": "MONDAY", "startTime": "10:00", "endTime": "12:00", "slotMinutes": 30}""";
	private static final String SLOT = """
			{"startsAt": "2099-01-05T10:00:00Z", "durationMinutes": 30}""";

	// The browser reaches these with the mentor's own token; the id in the path is the only thing naming whose
	// availability changes, so a token may only name itself.
	@Test
	void refusesTouchingAnotherMentorsAvailability() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000701");
		UUID otherMentor = UUID.fromString("00000000-0000-0000-0000-000000000702");
		UUID item = UUID.fromString("00000000-0000-0000-0000-000000000703");

		for (MockHttpServletRequestBuilder call : List.of(
				get("/api/mentors/{id}/availability-rules", otherMentor),
				post("/api/mentors/{id}/availability-rules", otherMentor)
						.contentType(MediaType.APPLICATION_JSON).content(RULE),
				delete("/api/mentors/{id}/availability-rules/{ruleId}", otherMentor, item),
				post("/api/mentors/{id}/availability", otherMentor)
						.contentType(MediaType.APPLICATION_JSON).content(SLOT),
				delete("/api/mentors/{id}/availability/{slotId}", otherMentor, item))) {
			mockMvc.perform(call.with(signedInAs(signedIn, UserRole.MENTOR)))
					.andExpect(status().isBadRequest());
		}

		verifyNoInteractions(mentorProfileService);
	}

	@Test
	void letsAMentorChangeTheirOwnAvailability() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000701");
		UUID item = UUID.fromString("00000000-0000-0000-0000-000000000703");

		mockMvc.perform(post("/api/mentors/{id}/availability", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON).content(SLOT))
				.andExpect(status().isCreated());
		mockMvc.perform(post("/api/mentors/{id}/availability-rules", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON).content(RULE))
				.andExpect(status().isCreated());
		mockMvc.perform(delete("/api/mentors/{id}/availability/{slotId}", signedIn, item)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isNoContent());

		verify(mentorProfileService).createAvailabilitySlot(eq(signedIn),
				any(CreateMentorAvailabilitySlotRequest.class));
		verify(mentorProfileService).createAvailabilityRule(eq(signedIn),
				any(CreateMentorAvailabilityRuleRequest.class));
		verify(mentorProfileService).deleteAvailabilitySlot(signedIn, item);
	}

	@Test
	void refusesAnAvailabilityChangeWithoutAnAccountSession() throws Exception {
		UUID mentor = UUID.fromString("00000000-0000-0000-0000-000000000701");

		mockMvc.perform(post("/api/mentors/{id}/availability", mentor)
				.with(user("test-user"))
				.contentType(MediaType.APPLICATION_JSON).content(SLOT))
				.andExpect(status().isUnauthorized());

		verifyNoInteractions(mentorProfileService);
	}

	@Test
	void readsAMentorAndTheirOpenTimesAsTheSignedInCaller() throws Exception {
		UUID mentor = UUID.fromString("00000000-0000-0000-0000-000000000811");
		UUID mentee = UUID.fromString("00000000-0000-0000-0000-000000000812");

		mockMvc.perform(get("/api/mentors/{id}", mentor).with(signedInAs(mentee, UserRole.MENTOR)))
				.andExpect(status().isOk());
		mockMvc.perform(get("/api/mentors/{id}/availability", mentor).with(signedInAs(mentee, UserRole.MENTOR)))
				.andExpect(status().isOk());

		verify(mentorProfileService).findReadable(mentor, mentee);
		verify(mentorProfileService).findReadableAvailability(mentor, mentee);
	}

	@Test
	void aSignedInCallerReadsAMentorAsThemselvesWhateverActorIsSent() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000813");
		UUID mentor = UUID.fromString("00000000-0000-0000-0000-000000000814");

		mockMvc.perform(get("/api/mentors/{id}", mentor).param("actorId", mentor.toString())
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isOk());

		verify(mentorProfileService).findReadable(mentor, signedIn);
	}

	@Test
	void refusesToReadAnotherMentorsAvailabilitySettings() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");
		UUID otherMentor = UUID.fromString("00000000-0000-0000-0000-000000000802");

		mockMvc.perform(get("/api/mentors/{id}/availability-settings", otherMentor)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(mentorProfileService);
	}

	@Test
	void letsAMentorReadTheirOwnAvailabilitySettings() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");

		mockMvc.perform(get("/api/mentors/{id}/availability-settings", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isOk());

		verify(mentorProfileService).findAvailabilitySettings(signedIn);
	}

	@Test
	void refusesToSaveAnotherMentorsAvailabilitySettings() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");
		UUID otherMentor = UUID.fromString("00000000-0000-0000-0000-000000000802");

		mockMvc.perform(put("/api/mentors/{id}/availability-settings", otherMentor)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"rules": [], "exceptions": [], "menteeCapacity": null,
						 "defaultMeetingDurationMinutes": 45, "meetingBufferMinutes": 15}
						"""))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(mentorProfileService);
	}

	@Test
	void listsTheMentorsTheNamedMenteeCanReach() throws Exception {
		UUID menteeId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		when(mentorProfileService.findReachable(menteeId)).thenReturn(List.of());

		mockMvc.perform(get("/api/mentors").with(signedInAs(menteeId, UserRole.MENTOR)))
				.andExpect(status().isOk());

		verify(mentorProfileService).findReachable(menteeId);
	}

	// Signed in to Spring, but not as an account (no session cookie or Firebase account): nobody to check.
	@Test
	void readingMentorsNeedsAnAccountSession() throws Exception {
		UUID mentor = UUID.fromString("00000000-0000-0000-0000-000000000811");
		mockMvc.perform(get("/api/mentors").with(user("test-user"))).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/mentors/{id}", mentor).with(user("test-user"))).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/mentors/{id}/availability", mentor).with(user("test-user")))
				.andExpect(status().isUnauthorized());
		verifyNoInteractions(mentorProfileService);
	}
}
