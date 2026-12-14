package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.PeerExperienceKind;
import com.dps.teknokent.domain.PeerSessionCancelCategory;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.PeerTopicLevel;
import com.dps.teknokent.dto.requests.PeerMentorProfileDraft;
import com.dps.teknokent.dto.requests.SavePeerMentorProfileRequest;
import com.dps.teknokent.dto.responses.AdviseeProfileResponse;
import com.dps.teknokent.dto.responses.AppointmentResponse;
import com.dps.teknokent.dto.responses.MeetingAssistantShareResponse;
import com.dps.teknokent.dto.responses.MentorAvailabilityRuleResponse;
import com.dps.teknokent.dto.responses.MentorAvailabilitySlotResponse;
import com.dps.teknokent.dto.responses.PeerCategoryCountResponse;
import com.dps.teknokent.dto.responses.PeerExperienceCardResponse;
import com.dps.teknokent.dto.responses.PeerMenteeProfileResponse;
import com.dps.teknokent.dto.responses.PeerMentorCardResponse;
import com.dps.teknokent.dto.responses.PeerMentorDetailResponse;
import com.dps.teknokent.dto.responses.PeerMentorMatchResponse;
import com.dps.teknokent.dto.responses.PeerMentorProfileDraftResponse;
import com.dps.teknokent.dto.responses.PeerMentoringRequestResponse;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.service.PeerAppointmentService;
import com.dps.teknokent.service.PeerCancellationService;
import com.dps.teknokent.service.PeerMeetingProposalService;
import com.dps.teknokent.service.PeerMentorDraftService;
import com.dps.teknokent.service.PeerMentoringService;
import com.dps.teknokent.service.PeerRecordingService;
import com.dps.teknokent.service.StudentProfileCompletionService;

@WebMvcTest(PeerMentoringController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "app.edition=ODTU")
class PeerMentoringControllerTest {

	private static final UUID ACTOR = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID MENTOR = UUID.fromString("00000000-0000-0000-0000-0000000000d1");

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private PeerMentoringService peerMentoringService;

	@MockitoBean
	private PeerAppointmentService peerAppointmentService;

	@MockitoBean
	private PeerRecordingService peerRecordingService;

	@MockitoBean
	private PeerCancellationService peerCancellationService;

	@MockitoBean
	private PeerMentorDraftService peerMentorDraftService;

	@MockitoBean
	private PeerMeetingProposalService peerMeetingProposalService;

	@MockitoBean
	private StudentProfileCompletionService studentProfileCompletionService;

	@Test
	void theNewReadsNeedTheServiceCredential() throws Exception {
		mockMvc.perform(get("/api/peer-mentoring/mentors/" + MENTOR)).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/peer-mentoring/mentor-counts")).andExpect(status().isUnauthorized());
		verifyNoInteractions(peerMentoringService);
	}

	@Test
	void aParticipantGivesConsentToRecordTheirSessionAndReadsTheRecording() throws Exception {
		UUID meeting = UUID.fromString("00000000-0000-0000-0000-0000000000e1");
		when(peerRecordingService.setConsent(ACTOR, meeting, true))
				.thenReturn(
						new AppointmentResponse.Recording(true, true, false, true, false, false, false, false, false,
								false, false, false, false, false, false));
		when(peerRecordingService.recording(ACTOR, meeting))
				.thenReturn(MeetingAssistantShareResponse.empty(meeting));
		String consent = "/api/peer-mentoring/appointments/" + meeting + "/recording-consent";

		mockMvc.perform(put(consent).contentType(MediaType.APPLICATION_JSON).content("{\"consent\":true}"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(put(consent).with(signedInAs(ACTOR)).contentType(MediaType.APPLICATION_JSON)
				.content("{}")).andExpect(status().isBadRequest());
		mockMvc.perform(put(consent).with(signedInAs(ACTOR)).contentType(MediaType.APPLICATION_JSON)
				.content("{\"consent\":true}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.changeable").value(true))
				.andExpect(jsonPath("$.mine").value(true))
				.andExpect(jsonPath("$.theirs").value(false));
		mockMvc.perform(get("/api/peer-mentoring/appointments/" + meeting + "/recording").with(signedInAs(ACTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.meetingId").value(meeting.toString()));
		verify(peerRecordingService).setConsent(ACTOR, meeting, true);
	}

	@Test
	void eitherStudentSuggestsAnotherTimeForTheirMatchAsThemselves() throws Exception {
		UUID request = UUID.fromString("00000000-0000-0000-0000-0000000000f2");
		UUID slot = UUID.fromString("00000000-0000-0000-0000-0000000000f3");
		String path = "/api/peer-mentoring/requests/" + request + "/proposals";

		mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{\"slotId\":\"" + slot + "\"}"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(post(path).with(signedInAs(ACTOR)).contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post(path).with(signedInAs(ACTOR)).param("actorId", MENTOR.toString())
				.contentType(MediaType.APPLICATION_JSON).content("{\"slotId\":\"" + slot + "\"}"))
				.andExpect(status().isNoContent());

		verify(peerMeetingProposalService).suggest(ACTOR, request, slot);
	}

	@Test
	void eitherStudentSeesTheTimesTheyMaySuggestAsThemselves() throws Exception {
		UUID request = UUID.fromString("00000000-0000-0000-0000-0000000000f4");
		MentorAvailabilitySlot free = new MentorAvailabilitySlot();
		free.setId(UUID.fromString("00000000-0000-0000-0000-0000000000f5"));
		free.setStartsAt(Instant.parse("2026-12-20T09:00:00Z"));
		free.setDurationMinutes(45);
		when(peerMeetingProposalService.slotsFor(ACTOR, request)).thenReturn(List.of(free));
		String path = "/api/peer-mentoring/requests/" + request + "/proposals/slots";

		mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
		mockMvc.perform(get(path).with(signedInAs(ACTOR)).param("actorId", MENTOR.toString()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value(free.getId().toString()))
				.andExpect(jsonPath("$[0].booked").value(false));
	}

	@Test
	void eitherStudentEndsAMentoringWithAnOptionalReason() throws Exception {
		UUID request = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
		String path = "/api/peer-mentoring/requests/" + request + "/cancellation";
		when(peerCancellationService.cancelMentoring(ACTOR, request, "Staj buldum"))
				.thenReturn(new PeerMentoringRequestResponse(request,
						new PeerMentoringRequestResponse.Person(MENTOR, "Mert", null),
						new PeerMentoringRequestResponse.Person(ACTOR, "Ayşe", null),
						PeerTopicCategory.CAREER_INTERNSHIP, "CV", MentorshipRequestStatus.CANCELLED,
						Instant.parse("2026-12-01T09:00:00Z"), Instant.parse("2026-12-02T09:00:00Z"), null, null,
						new PeerMentoringRequestResponse.Cancellation(ACTOR, Instant.parse("2026-12-06T19:00:00Z"),
								"Staj buldum")));

		mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(post(path).with(signedInAs(ACTOR)).contentType(MediaType.APPLICATION_JSON)
				.content("{\"reason\":\"" + "x".repeat(501) + "\"}")).andExpect(status().isBadRequest());
		mockMvc.perform(post(path).with(signedInAs(ACTOR)).contentType(MediaType.APPLICATION_JSON)
				.content("{\"reason\":\"Staj buldum\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("CANCELLED"))
				.andExpect(jsonPath("$.cancellation.byUserId").value(ACTOR.toString()))
				.andExpect(jsonPath("$.cancellation.reason").value("Staj buldum"));
		mockMvc.perform(post(path).with(signedInAs(ACTOR))).andExpect(status().isOk());
		verify(peerCancellationService).cancelMentoring(ACTOR, request, "Staj buldum");
		verify(peerCancellationService).cancelMentoring(ACTOR, request, null);
	}

	@Test
	void eitherStudentCancelsOneSession() throws Exception {
		UUID meeting = UUID.fromString("00000000-0000-0000-0000-0000000000f2");
		String path = "/api/peer-mentoring/appointments/" + meeting + "/cancellation";

		mockMvc.perform(post(path)).andExpect(status().isUnauthorized());
		mockMvc.perform(post(path).with(signedInAs(ACTOR)).contentType(MediaType.APPLICATION_JSON)
				.content("{\"category\":\"EXAM_OR_CLASS\",\"note\":\"Sınavım var\"}"))
				.andExpect(status().isNoContent());
		mockMvc.perform(post(path).with(signedInAs(ACTOR)).contentType(MediaType.APPLICATION_JSON)
				.content("{\"category\":\"PERSONAL\"}")).andExpect(status().isNoContent());
		verify(peerCancellationService).cancelSession(ACTOR, meeting, PeerSessionCancelCategory.EXAM_OR_CLASS,
				"Sınavım var");
		verify(peerCancellationService).cancelSession(ACTOR, meeting, PeerSessionCancelCategory.PERSONAL, null);
	}

	@Test
	void aSessionCancelNeedsAKnownReasonCategoryAndAShortNote() throws Exception {
		String path = "/api/peer-mentoring/appointments/00000000-0000-0000-0000-0000000000f2/cancellation";

		mockMvc.perform(post(path).with(signedInAs(ACTOR))).andExpect(status().isBadRequest());
		mockMvc.perform(post(path).with(signedInAs(ACTOR)).contentType(MediaType.APPLICATION_JSON)
				.content("{\"note\":\"Sınavım var\"}")).andExpect(status().isBadRequest());
		mockMvc.perform(post(path).with(signedInAs(ACTOR)).contentType(MediaType.APPLICATION_JSON)
				.content("{\"category\":\"HEALTH\"}")).andExpect(status().isBadRequest());
		mockMvc.perform(post(path).with(signedInAs(ACTOR)).contentType(MediaType.APPLICATION_JSON)
				.content("{\"category\":\"OTHER\",\"note\":\"" + "x".repeat(501) + "\"}"))
				.andExpect(status().isBadRequest());
		verifyNoInteractions(peerCancellationService);
	}

	@Test
	void aParticipantStopsAndDeletesTheirSessionsRecording() throws Exception {
		UUID meeting = UUID.fromString("00000000-0000-0000-0000-0000000000e2");
		when(peerRecordingService.stop(ACTOR, meeting)).thenReturn(new AppointmentResponse.Recording(
				false, true, false, true, true, false, false, false, false, false, true, true, false, false, false));
		when(peerRecordingService.delete(ACTOR, meeting)).thenReturn(new AppointmentResponse.Recording(
				false, true, false, true, true, false, false, false, false, false, true, false, true, false, false));
		String recording = "/api/peer-mentoring/appointments/" + meeting + "/recording";

		mockMvc.perform(post(recording + "/stop")).andExpect(status().isUnauthorized());
		mockMvc.perform(delete(recording)).andExpect(status().isUnauthorized());
		mockMvc.perform(post(recording + "/stop").with(signedInAs(ACTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.stopped").value(true));
		mockMvc.perform(delete(recording).with(signedInAs(ACTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.deleted").value(true));
	}

	@Test
	void aMenteeIsSharedWithTheirMentorWithoutAnEmail() throws Exception {
		when(studentProfileCompletionService.forPeerMentor(ACTOR, MENTOR)).thenReturn(new PeerMenteeProfileResponse(
				new PeerMentoringRequestResponse.Person(MENTOR, "Zeynep Koç", "Psikoloji"),
				new AdviseeProfileResponse.Interests(List.of(PeerTopicCategory.CAREER_INTERNSHIP), List.of("cv")),
				"Yaz stajı bulmak"));

		mockMvc.perform(get("/api/peer-mentoring/mentees/" + MENTOR)).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/peer-mentoring/mentees/" + MENTOR).with(signedInAs(ACTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.mentee.fullName").value("Zeynep Koç"))
				.andExpect(jsonPath("$.interests.topics[0]").value("CAREER_INTERNSHIP"))
				.andExpect(jsonPath("$.goal").value("Yaz stajı bulmak"))
				.andExpect(jsonPath("$.mentee.email").doesNotExist());
	}

	@Test
	void theDirectoryPassesTheSubTopicAndThisWeekFilters() throws Exception {
		mockMvc.perform(get("/api/peer-mentoring/mentors")
				.param("actorId", ACTOR.toString())
				.param("category", "CAREER_INTERNSHIP")
				.param("subTopic", "cv")
				.param("availableThisWeek", "true")
				.with(signedInAs(ACTOR)))
				.andExpect(status().isOk());

		verify(peerMentoringService).mentors(ACTOR, PeerTopicCategory.CAREER_INTERNSHIP, null, "cv", true);
	}

	@Test
	void withoutTheNewFiltersTheDirectoryAnswersAsBefore() throws Exception {
		mockMvc.perform(get("/api/peer-mentoring/mentors").with(signedInAs(ACTOR)))
				.andExpect(status().isOk());

		verify(peerMentoringService).mentors(ACTOR, null, null, null, false);
	}

	@Test
	void oneMentorsProfileCarriesTheWizardAnswersAndHoursButNoEmail() throws Exception {
		when(peerMentoringService.mentor(ACTOR, MENTOR)).thenReturn(new PeerMentorDetailResponse(MENTOR,
				"Zeynep Demir", "Bilgisayar Mühendisliği", 4, List.of(PeerTopicCategory.CAREER_INTERNSHIP),
				"CV ve staj", List.of(), false, true, List.of(), true, List.of("cv"), List.of("CENG 315"), List.of(),
				null, null, List.of(new MentorAvailabilityRuleResponse(UUID.randomUUID(), DayOfWeek.TUESDAY,
						LocalTime.of(18, 0), LocalTime.of(20, 0), 60)),
				Map.of(PeerTopicCategory.CAREER_INTERNSHIP, PeerTopicLevel.ADVANCED),
				List.of(new PeerExperienceCardResponse(PeerExperienceKind.INTERNSHIP, "Yazılım stajyeri", "Aselsan",
						YearMonth.of(2025, 6), null, null)),
				null));

		mockMvc.perform(get("/api/peer-mentoring/mentors/" + MENTOR).with(signedInAs(ACTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.mentorId").value(MENTOR.toString()))
				.andExpect(jsonPath("$.availableThisWeek").value(true))
				.andExpect(jsonPath("$.subTopics[0]").value("cv"))
				.andExpect(jsonPath("$.weeklyHours[0].dayOfWeek").value("TUESDAY"))
				.andExpect(jsonPath("$.levels.CAREER_INTERNSHIP").value("ADVANCED"))
				.andExpect(jsonPath("$.experiences[0].startedOn").value("2025-06"))
				.andExpect(jsonPath("$.experiences[0].endedOn").doesNotExist())
				.andExpect(jsonPath("$.email").doesNotExist());
	}

	@Test
	void theCapacityAndTheRequestSwitchAreSavedTogetherAndTheSwitchIsRequired() throws Exception {
		mockMvc.perform(put("/api/peer-mentoring/profile/intake").with(signedInAs(ACTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"menteeCapacity\":4,\"acceptingRequests\":false}"))
				.andExpect(status().isOk());
		verify(peerMentoringService).saveIntake(ACTOR, 4, false);

		for (String body : List.of("{\"menteeCapacity\":0,\"acceptingRequests\":true}",
				"{\"menteeCapacity\":51,\"acceptingRequests\":true}", "{\"menteeCapacity\":3}")) {
			mockMvc.perform(put("/api/peer-mentoring/profile/intake").with(signedInAs(ACTOR))
					.contentType(MediaType.APPLICATION_JSON).content(body))
					.andExpect(status().isBadRequest());
		}
		mockMvc.perform(put("/api/peer-mentoring/profile/intake").contentType(MediaType.APPLICATION_JSON)
				.content("{\"menteeCapacity\":4,\"acceptingRequests\":false}"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void aMentorsFreeTimesAreForTheSignedInStudent() throws Exception {
		UUID slotId = UUID.fromString("00000000-0000-0000-0000-0000000000e1");
		when(peerMentoringService.slots(ACTOR, MENTOR)).thenReturn(List.of(new MentorAvailabilitySlotResponse(
				slotId, Instant.parse("2099-03-04T14:00:00Z"), 30, false)));

		mockMvc.perform(get("/api/peer-mentoring/mentors/" + MENTOR + "/slots")).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/peer-mentoring/mentors/" + MENTOR + "/slots").with(signedInAs(ACTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value(slotId.toString()))
				.andExpect(jsonPath("$[0].startsAt").value("2099-03-04T14:00:00Z"))
				.andExpect(jsonPath("$[0].durationMinutes").value(30));
	}

	@Test
	void aRequestWithoutAPickedTimeIsABadRequest() throws Exception {
		mockMvc.perform(post("/api/peer-mentoring/requests").with(signedInAs(ACTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"mentorId": "%s", "category": "CAREER_INTERNSHIP",
						 "message": "Staj başvurusu için CV'me bakar mısın?"}
						""".formatted(MENTOR)))
				.andExpect(status().isBadRequest());
		verifyNoInteractions(peerMentoringService);
	}

	@Test
	void aMentorTheDirectoryDoesNotListIsNotFound() throws Exception {
		when(peerMentoringService.mentor(ACTOR, MENTOR))
				.thenThrow(new ResourceNotFoundException("Peer mentor not found"));

		mockMvc.perform(get("/api/peer-mentoring/mentors/" + MENTOR).with(signedInAs(ACTOR)))
				.andExpect(status().isNotFound());
	}

	@Test
	void theWizardsCardsAndLevelsBindFromJsonWithMonthsAsYearAndMonth() throws Exception {
		mockMvc.perform(put("/api/peer-mentoring/profile").with(signedInAs(ACTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"actorId": "%s", "categories": ["CAREER_INTERNSHIP"], "subTopics": [],
						 "helpWith": "Staj başvurusunda yardımcı olabilirim.",
						 "levels": {"CAREER_INTERNSHIP": "INTERMEDIATE"},
						 "experiences": [{"kind": "INTERNSHIP", "title": "Staj", "startedOn": "2025-06"}]}
						""".formatted(ACTOR)))
				.andExpect(status().isOk());

		ArgumentCaptor<SavePeerMentorProfileRequest> saved = ArgumentCaptor
				.forClass(SavePeerMentorProfileRequest.class);
		verify(peerMentoringService).saveProfile(org.mockito.ArgumentMatchers.eq(ACTOR), saved.capture());
		assertThat(saved.getValue().levels()).containsEntry(PeerTopicCategory.CAREER_INTERNSHIP,
				PeerTopicLevel.INTERMEDIATE);
		assertThat(saved.getValue().experiences()).singleElement()
				.satisfies(card -> assertThat(card.startedOn()).isEqualTo(YearMonth.of(2025, 6)));
	}

	@Test
	void aCardWithoutAKindOrStartIsABadRequest() throws Exception {
		mockMvc.perform(put("/api/peer-mentoring/profile").with(signedInAs(ACTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"actorId": "%s", "categories": ["CAREER_INTERNSHIP"], "subTopics": [],
						 "helpWith": "Staj başvurusunda yardımcı olabilirim.",
						 "experiences": [{"title": "Staj"}]}
						""".formatted(ACTOR)))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(peerMentoringService);
	}

	@Test
	void aMonthNotWrittenAsYearAndMonthAnUnknownCategoryOrElevenCardsAreBadRequests() throws Exception {
		String card = "{\"kind\": \"JOB\", \"title\": \"İş\", \"startedOn\": \"2025-06\"}";
		for (String extra : List.of(
				"\"experiences\": [{\"kind\": \"JOB\", \"title\": \"İş\", \"startedOn\": \"2025-06-01\"}]",
				"\"levels\": {\"ASTRONOMY\": \"BASIC\"}",
				"\"levels\": {\"CAREER_INTERNSHIP\": null}",
				"\"meetingPlace\": \"<a href=x>Kütüphane</a>\"",
				"\"meetingPlace\": \"%s\"".formatted("K".repeat(201)),
				"\"experiences\": [" + String.join(",", java.util.Collections.nCopies(11, card)) + "]")) {
			mockMvc.perform(put("/api/peer-mentoring/profile").with(signedInAs(ACTOR))
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
							{"actorId": "%s", "categories": ["CAREER_INTERNSHIP"], "subTopics": [],
							 "helpWith": "Staj başvurusunda yardımcı olabilirim.", %s}
							""".formatted(ACTOR, extra)))
					.andExpect(status().isBadRequest());
		}

		verifyNoInteractions(peerMentoringService);
	}

	@Test
	void aDraftIsReadSavedAndRemovedForTheActor() throws Exception {
		PeerMentorProfileDraft draft = new PeerMentorProfileDraft("topics",
				List.of(PeerTopicCategory.CAREER_INTERNSHIP),
				null, null, null, null, "Sta", null, null, null, null);
		when(peerMentorDraftService.find(ACTOR)).thenReturn(new PeerMentorProfileDraftResponse(draft,
				java.time.Instant.parse("2026-11-12T11:05:00Z")));

		mockMvc.perform(get("/api/peer-mentoring/profile/draft").with(signedInAs(ACTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.draft.step").value("topics"))
				.andExpect(jsonPath("$.draft.helpWith").value("Sta"))
				.andExpect(jsonPath("$.updatedAt").value("2026-11-12T11:05:00Z"));

		mockMvc.perform(put("/api/peer-mentoring/profile/draft").with(signedInAs(ACTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"actorId\": \"%s\", \"draft\": {\"step\": \"topics\", \"helpWith\": \"Sta\"}}"
						.formatted(ACTOR)))
				.andExpect(status().isOk());
		verify(peerMentorDraftService).save(org.mockito.ArgumentMatchers.eq(ACTOR),
				org.mockito.ArgumentMatchers.argThat(saved -> "Sta".equals(saved.helpWith())));

		mockMvc.perform(delete("/api/peer-mentoring/profile/draft").with(signedInAs(ACTOR)))
				.andExpect(status().isNoContent());
		verify(peerMentorDraftService).delete(ACTOR);
	}

	@Test
	void aDraftNeedsItsBodyAndKeepsThePublishLimits() throws Exception {
		for (String body : List.of("{\"actorId\": \"%s\"}",
				"{\"actorId\": \"%s\", \"draft\": {\"helpWith\": \"" + "a".repeat(2001) + "\"}}",
				"{\"actorId\": \"%s\", \"draft\": {\"experiences\": [{\"title\": \"" + "b".repeat(201) + "\"}]}}",
				"{\"actorId\": \"%s\", \"draft\": {\"meetingPlace\": \"" + "c".repeat(201) + "\"}}",
				"{\"actorId\": \"%s\", \"draft\": {\"meetingPlace\": \"<b>Kütüphane</b>\"}}")) {
			mockMvc.perform(put("/api/peer-mentoring/profile/draft").with(signedInAs(ACTOR))
					.contentType(MediaType.APPLICATION_JSON)
					.content(body.formatted(ACTOR)))
					.andExpect(status().isBadRequest());
		}
		verifyNoInteractions(peerMentorDraftService);
	}

	@Test
	void countsComePerActiveCategory() throws Exception {
		when(peerMentoringService.mentorCounts(ACTOR)).thenReturn(List.of(
				new PeerCategoryCountResponse(PeerTopicCategory.CAREER_INTERNSHIP, 3)));

		mockMvc.perform(get("/api/peer-mentoring/mentor-counts").with(signedInAs(ACTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].category").value("CAREER_INTERNSHIP"))
				.andExpect(jsonPath("$[0].mentorCount").value(3));
	}

	@Test
	void aMatchIsForTheSignedInStudentWhateverTheRequestNames() throws Exception {
		when(peerMentoringService.match(ACTOR, PeerTopicCategory.CAREER_INTERNSHIP, List.of("cv", "interview"), true))
				.thenReturn(new PeerMentorMatchResponse(1, List.of(new PeerMentorMatchResponse.Match(
						new PeerMentorCardResponse(MENTOR, "Zeynep Demir", "Psikoloji", 4,
								List.of(PeerTopicCategory.CAREER_INTERNSHIP), List.of("cv"), "CV ve staj", List.of(),
								false, true,
								List.of(), true, null),
						List.of("cv"), PeerTopicLevel.ADVANCED)),
						List.of(new PeerCategoryCountResponse(PeerTopicCategory.INTERNATIONAL, 2))));

		mockMvc.perform(get("/api/peer-mentoring/match")
				.param("actorId", MENTOR.toString())
				.param("category", "CAREER_INTERNSHIP")
				.param("subTopics", "cv,interview")
				.param("thisWeek", "true")
				.with(signedInAs(ACTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.total").value(1))
				.andExpect(jsonPath("$.mentors[0].mentor.mentorId").value(MENTOR.toString()))
				.andExpect(jsonPath("$.mentors[0].mentor.email").doesNotExist())
				.andExpect(jsonPath("$.mentors[0].load").doesNotExist())
				.andExpect(jsonPath("$.mentors[0].subTopics[0]").value("cv"))
				.andExpect(jsonPath("$.mentors[0].level").value("ADVANCED"))
				.andExpect(jsonPath("$.otherTopics[0].category").value("INTERNATIONAL"));
	}

	@Test
	void aMatchNeedsASessionAndAKnownTopic() throws Exception {
		mockMvc.perform(get("/api/peer-mentoring/match").param("category", "CAREER_INTERNSHIP"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/peer-mentoring/match").with(signedInAs(ACTOR))).andExpect(status().isBadRequest());
		mockMvc.perform(get("/api/peer-mentoring/match").param("category", "FINTECH").with(signedInAs(ACTOR)))
				.andExpect(status().isBadRequest());
		verifyNoInteractions(peerMentoringService);
	}

	@Test
	void aMatchWithoutSubTopicsOrHurryAsksForTheTopicAlone() throws Exception {
		mockMvc.perform(get("/api/peer-mentoring/match").param("category", "CAMPUS_LIFE").with(signedInAs(ACTOR)))
				.andExpect(status().isOk());

		verify(peerMentoringService).match(ACTOR, PeerTopicCategory.CAMPUS_LIFE, List.of(), false);
	}
}
