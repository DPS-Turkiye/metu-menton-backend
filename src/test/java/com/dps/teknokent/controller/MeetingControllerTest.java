package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateMeetingRequest;
import com.dps.teknokent.dto.requests.UpdateMeetingRequest;
import com.dps.teknokent.dto.responses.MeetingFeedbackResponse;
import com.dps.teknokent.dto.responses.MeetingResponse;
import com.dps.teknokent.security.AppUserPrincipal;
import com.dps.teknokent.service.MeetingService;

@WebMvcTest(MeetingController.class)
@Import(SecurityConfig.class)
class MeetingControllerTest {

	private static final UUID CALLER = UUID.fromString("00000000-0000-0000-0000-000000000999");

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private MeetingService meetingService;

	@Test
	void requiresAuthenticationForMeetings() throws Exception {
		mockMvc.perform(get("/api/meetings"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void returnsMeetingsForTheOrganization() throws Exception {
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000002");

		when(meetingService.findAll(CALLER, organizationId, null)).thenReturn(List.of(new MeetingResponse(
				UUID.fromString("00000000-0000-0000-0000-000000000011"),
				null,
				organizationId,
				"Teknokent",
				mentorId,
				"Dr. Kemal Arslan",
				Instant.parse("2026-09-05T10:00:00Z"),
				60,
				"Product strategy review",
				"Bring questions",
				"Action items will be shared",
				"https://meet.google.com/xyz-abc-def",
				MeetingStatus.SCHEDULED,
				false,
				null,
				null,
				null)));

		mockMvc.perform(
				get("/api/meetings").param("organizationId", organizationId.toString()).with(signedInAs(CALLER)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].organizationId").value(organizationId.toString()))
				.andExpect(jsonPath("$[0].mentorName").value("Dr. Kemal Arslan"))
				.andExpect(jsonPath("$[0].status").value("SCHEDULED"))
				.andExpect(jsonPath("$[0].transcribeRequested").value(false));
	}

	@Test
	void returnsMeetingsForSpecificOrganization() throws Exception {
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000003");

		when(meetingService.findAll(CALLER, organizationId, null)).thenReturn(List.of(new MeetingResponse(
				UUID.fromString("00000000-0000-0000-0000-000000000022"),
				null,
				organizationId,
				"Teknokent",
				mentorId,
				"Ece Toprak",
				Instant.parse("2026-09-10T14:30:00Z"),
				90,
				"MVP review",
				"Focus on adoption metrics",
				"Follow-up after the meeting",
				"https://meet.google.com/abc-defg-hij",
				MeetingStatus.SCHEDULED,
				false,
				null,
				null,
				null)));

		mockMvc.perform(get("/api/meetings")
				.param("organizationId", organizationId.toString())
				.with(signedInAs(CALLER)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value("00000000-0000-0000-0000-000000000022"))
				.andExpect(jsonPath("$[0].status").value("SCHEDULED"));
	}

	@Test
	void returnsMeetingsForSpecificMentorAcrossOrganizations() throws Exception {
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000004");

		when(meetingService.findAll(mentorId, null, mentorId)).thenReturn(List.of(new MeetingResponse(
				UUID.fromString("00000000-0000-0000-0000-000000000044"),
				null,
				organizationId,
				"GreenLoop",
				mentorId,
				"Leyla Aksoy",
				Instant.parse("2026-09-12T09:00:00Z"),
				60,
				"Mentorship check-in",
				null,
				null,
				"https://meet.google.com/mno-pqr-stu",
				MeetingStatus.SCHEDULED,
				false,
				null,
				null,
				null)));

		mockMvc.perform(get("/api/meetings")
				.param("mentorId", mentorId.toString())
				.with(signedInAs(mentorId, UserRole.MENTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value("00000000-0000-0000-0000-000000000044"))
				.andExpect(jsonPath("$[0].mentorName").value("Leyla Aksoy"));
	}

	@Test
	void createsMeeting() throws Exception {
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000002");
		UUID meetingId = UUID.fromString("00000000-0000-0000-0000-000000000033");

		when(meetingService.create(eq(CALLER), any(CreateMeetingRequest.class))).thenReturn(new MeetingResponse(
				meetingId,
				null,
				organizationId,
				"Teknokent",
				mentorId,
				"Dr. Kemal Arslan",
				Instant.parse("2026-09-15T16:00:00Z"),
				45,
				"Growth roadmap session",
				"Discuss next milestone",
				"Share the final plan after meeting",
				"https://meet.google.com/alpha-beta-gamma",
				MeetingStatus.SCHEDULED,
				false,
				null,
				null,
				null));

		mockMvc.perform(post("/api/meetings")
				.with(signedInAs(CALLER))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "organizationId": "00000000-0000-0000-0000-000000000001",
						  "mentorId": "00000000-0000-0000-0000-000000000002",
						  "scheduledAt": "2026-09-15T16:00:00Z",
						  "durationMinutes": 45,
						  "agenda": "Growth roadmap session",
						  "notes": "Discuss next milestone",
						  "outcomes": "Share the final plan after meeting",
						  "meetLink": "https://meet.google.com/alpha-beta-gamma",
						  "status": "SCHEDULED",
						  "transcribeRequested": true
						}
						"""))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.id").value(meetingId.toString()))
				.andExpect(jsonPath("$.agenda").value("Growth roadmap session"))
				.andExpect(jsonPath("$.status").value("SCHEDULED"));
	}

	@Test
	void rejectsCreateMeetingWhenDurationIsZero() throws Exception {
		mockMvc.perform(post("/api/meetings")
				.with(user("test-user"))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "organizationId": "00000000-0000-0000-0000-000000000001",
						  "scheduledAt": "2026-09-15T16:00:00Z",
						  "durationMinutes": 0,
						  "agenda": "Invalid duration test",
						  "status": "SCHEDULED"
						}
						"""))
				.andExpect(status().isBadRequest());
	}

	@Test
	void deletesTheMeetingRoom() throws Exception {
		UUID meetingId = UUID.fromString("00000000-0000-0000-0000-000000000011");

		mockMvc.perform(delete("/api/meetings/" + meetingId).with(signedInAs(CALLER)))
				.andExpect(status().isNoContent());

		verify(meetingService).deleteRoom(meetingId, CALLER);
	}

	@Test
	void passesTheNamedActorOnServiceCredentialsToUpdateAndDelete() throws Exception {
		UUID meetingId = UUID.fromString("00000000-0000-0000-0000-000000000011");
		UUID actorId = UUID.fromString("00000000-0000-0000-0000-000000000021");

		mockMvc.perform(patch("/api/meetings/" + meetingId)
				.with(signedInAs(actorId, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"notes\":\"Not\"}"))
				.andExpect(status().isOk());
		mockMvc.perform(delete("/api/meetings/" + meetingId).with(signedInAs(actorId, UserRole.MENTOR)))
				.andExpect(status().isNoContent());

		verify(meetingService).update(eq(meetingId), eq(actorId), any(UpdateMeetingRequest.class));
		verify(meetingService).deleteRoom(meetingId, actorId);
	}

	@Test
	void aBearerCallerIsAlwaysThemselvesWhateverActorIdTheySend() throws Exception {
		UUID meetingId = UUID.fromString("00000000-0000-0000-0000-000000000011");
		UUID caller = UUID.fromString("00000000-0000-0000-0000-000000000031");

		mockMvc.perform(delete("/api/meetings/" + meetingId)
				.param("actorId", UUID.randomUUID().toString())
				.with(authentication(new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
						caller, "caller@test.dev", UserRole.MENTEE, UserAccountStatus.APPROVED, "caller-uid"), null,
						List.of()))))
				.andExpect(status().isNoContent());

		verify(meetingService).deleteRoom(meetingId, caller);
	}

	@Test
	void confirmsAndUndoesAHeldMeetingForTheSignedInMentor() throws Exception {
		UUID meetingId = UUID.randomUUID();
		UUID mentorId = UUID.randomUUID();

		mockMvc.perform(post("/api/meetings/" + meetingId + "/held")
				.param("mentorId", mentorId.toString())
				.with(signedInAs(mentorId)))
				.andExpect(status().isOk());
		mockMvc.perform(delete("/api/meetings/" + meetingId + "/held")
				.param("mentorId", mentorId.toString())
				.with(signedInAs(mentorId)))
				.andExpect(status().isOk());

		verify(meetingService).confirmHeld(meetingId, mentorId, true);
		verify(meetingService).confirmHeld(meetingId, mentorId, false);
	}

	@Test
	void marksAndUndoesANoShowForTheSignedInMentor() throws Exception {
		UUID meetingId = UUID.randomUUID();
		UUID mentorId = UUID.randomUUID();

		mockMvc.perform(post("/api/meetings/" + meetingId + "/no-show").with(signedInAs(mentorId)))
				.andExpect(status().isOk());
		mockMvc.perform(delete("/api/meetings/" + meetingId + "/no-show").with(signedInAs(mentorId)))
				.andExpect(status().isOk());

		verify(meetingService).markNoShow(meetingId, mentorId, true);
		verify(meetingService).markNoShow(meetingId, mentorId, false);
	}

	@Test
	void answersNoContentUntilTheAuthorHasRatedTheMeeting() throws Exception {
		UUID meetingId = UUID.randomUUID();
		UUID authorId = UUID.randomUUID();
		when(meetingService.findFeedback(meetingId, authorId)).thenReturn(Optional.empty());

		mockMvc.perform(get("/api/meetings/" + meetingId + "/feedback")
				.param("authorId", authorId.toString())
				.with(signedInAs(authorId)))
				.andExpect(status().isNoContent());

		when(meetingService.findFeedback(meetingId, authorId)).thenReturn(Optional.of(
				new MeetingFeedbackResponse(UUID.randomUUID(), meetingId, authorId,
						List.of(5, 4), List.of("Yol haritası"), Instant.now())));

		mockMvc.perform(get("/api/meetings/" + meetingId + "/feedback")
				.param("authorId", authorId.toString())
				.with(signedInAs(authorId)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.ratings[0]").value(5));
	}

	@Test
	void listsTheRatedMeetingsAmongSeveralInOneCall() throws Exception {
		UUID rated = UUID.randomUUID();
		UUID unrated = UUID.randomUUID();
		UUID authorId = UUID.randomUUID();
		when(meetingService.ratedMeetingIds(List.of(rated, unrated), authorId)).thenReturn(List.of(rated));

		mockMvc.perform(get("/api/meetings/feedback")
				.param("meetingIds", rated.toString(), unrated.toString())
				.param("authorId", authorId.toString())
				.with(signedInAs(authorId)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0]").value(rated.toString()));
	}

	// With the browser calling directly, the author in the query names nobody: the feedback is the caller's own.
	@Test
	void feedbackIsAlwaysTheSignedInCallersOwn() throws Exception {
		UUID signedIn = UUID.randomUUID();
		UUID someoneElse = UUID.randomUUID();
		UUID meetingId = UUID.randomUUID();
		when(meetingService.findFeedback(meetingId, signedIn)).thenReturn(Optional.empty());
		when(meetingService.ratedMeetingIds(List.of(meetingId), signedIn)).thenReturn(List.of());

		mockMvc.perform(get("/api/meetings/" + meetingId + "/feedback")
				.param("authorId", someoneElse.toString())
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isNoContent());
		mockMvc.perform(get("/api/meetings/feedback")
				.param("meetingIds", meetingId.toString())
				.param("authorId", someoneElse.toString())
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isOk());
		mockMvc.perform(post("/api/meetings/" + meetingId + "/feedback")
				.param("authorId", someoneElse.toString())
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"ratings": [5, 4, 5], "benefits": ["Yol haritası"]}"""));

		verify(meetingService).findFeedback(meetingId, signedIn);
		verify(meetingService).ratedMeetingIds(List.of(meetingId), signedIn);
		verify(meetingService).submitFeedback(eq(meetingId), eq(signedIn), any());
		verify(meetingService, never()).findFeedback(meetingId, someoneElse);
	}

	@Test
	void listsAndCreatesMeetingsAsTheSignedInCaller() throws Exception {
		UUID signedIn = UUID.randomUUID();
		UUID organizationId = UUID.randomUUID();
		when(meetingService.findAll(signedIn, organizationId, null)).thenReturn(List.of());

		mockMvc.perform(get("/api/meetings")
				.param("organizationId", organizationId.toString())
				.param("actorId", UUID.randomUUID().toString())
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isOk());
		mockMvc.perform(post("/api/meetings")
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"mentorId": "%s", "organizationId": "%s", "scheduledAt": "2099-01-05T10:00:00Z",
						 "durationMinutes": 45, "status": "SCHEDULED"}""".formatted(signedIn, organizationId)));

		verify(meetingService).findAll(signedIn, organizationId, null);
		verify(meetingService).create(eq(signedIn), any(CreateMeetingRequest.class));
	}

	// Signed in to Spring, but not as an account (no session cookie or Firebase account): nobody to check.
	@Test
	void refusesACallerWithoutAnAccountSession() throws Exception {
		UUID meetingId = UUID.fromString("00000000-0000-0000-0000-000000000011");
		mockMvc.perform(get("/api/meetings").param("organizationId", UUID.randomUUID().toString())
				.with(user("test-user")))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/meetings/{id}/room", meetingId).with(user("test-user")))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(patch("/api/meetings/" + meetingId).with(user("test-user"))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"notes\":\"Not\"}"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(delete("/api/meetings/" + meetingId).with(user("test-user")))
				.andExpect(status().isUnauthorized());
		verifyNoInteractions(meetingService);
	}
}
