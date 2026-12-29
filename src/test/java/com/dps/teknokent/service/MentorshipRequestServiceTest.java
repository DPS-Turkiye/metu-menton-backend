package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingProposalStatus;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestMessageType;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.MentorshipWorkspaceTab;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.AcceptProposedSlotRequest;
import com.dps.teknokent.dto.requests.CreateMentorshipRequestSubmission;
import com.dps.teknokent.dto.requests.DecideMentorshipRequest;
import com.dps.teknokent.dto.requests.PostMentorMessageRequest;
import com.dps.teknokent.dto.requests.RecommendationEvidenceSubmission;
import com.dps.teknokent.dto.requests.RecommendationItemSubmission;
import com.dps.teknokent.dto.requests.RecommendationSnapshotSubmission;
import com.dps.teknokent.dto.requests.ReplyToMentorshipRequest;
import com.dps.teknokent.dto.requests.ScheduleMentorshipRequest;
import com.dps.teknokent.dto.requests.UpdatePlannedSessionsRequest;
import com.dps.teknokent.dto.requests.WithdrawMentorshipRequest;
import com.dps.teknokent.dto.responses.MentorEvidenceResponse;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.MentorshipRequestMessage;
import com.dps.teknokent.entity.MentorshipRequestRecommendationItem;
import com.dps.teknokent.entity.MentorshipRequestRecommendationRun;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MeetingProposalRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorshipRequestMessageRepository;
import com.dps.teknokent.repository.MentorshipRequestRecommendationRunRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.MentorshipRequestWorkspaceQuery;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.Texts;

@ExtendWith(MockitoExtension.class)
class MentorshipRequestServiceTest {

	@Mock
	private MentorshipRequestRepository mentorshipRequestRepository;

	@Mock
	private MentorshipRequestWorkspaceQuery mentorshipRequestWorkspaceQuery;

	@Mock
	private MeetingProposalRepository meetingProposalRepository;

	@Mock
	private MentorshipRequestRecommendationRunRepository recommendationRunRepository;

	@Mock
	private MentorshipRequestMessageRepository mentorshipRequestMessageRepository;

	@Mock
	private MentorAvailabilitySlotRepository mentorAvailabilitySlotRepository;

	@Mock
	private MeetingRepository meetingRepository;

	@Mock
	private DomainLookupService domainLookupService;

	@Mock
	private MentorProfileService mentorProfileService;

	@Mock
	private NotificationService notificationService;

	@Mock
	private MailService mailService;

	@Mock
	private MessageMailService messageMailService;

	@Mock
	private DocumentRequestService documentRequestService;

	@Mock
	private MenteeProgramService menteeProgramService;

	@Mock
	private ProgramRepository programRepository;

	@Mock
	private StartupAccessService startupAccessService;
	@Mock
	private MentorEmailAccess mentorEmailAccess;

	@Mock
	private MentorSlotHolds mentorSlotHolds;

	@Mock
	private PeerBusyTimes peerBusyTimes;
	@Mock
	private IskurDayLock iskurDayLock;

	@InjectMocks
	private MentorshipRequestService mentorshipRequestService;

	@BeforeEach
	void requestStillAcceptedUnderTheLock() {
		lenient().when(mentorshipRequestRepository.findStatusById(REQUEST_ID))
				.thenReturn(Optional.of(MentorshipRequestStatus.ACCEPTED));
	}

	@Test
	void create_refusesASelfRequestBeforeLookingUpEitherSide() {
		UUID actorId = UUID.randomUUID();
		assertThatThrownBy(() -> mentorshipRequestService.create(
				submission(actorId, UUID.randomUUID(), actorId)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessage(Texts.forRequest("error.selfMentorshipRequest"));
		verify(mentorshipRequestRepository, never()).saveAndFlush(any());
	}

	@Test
	void findAll_returnsMappedRequestsInDescendingCreationOrder() {
		UUID requesterId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		AppUser requester = user(requesterId, "requester@tekno.com", "Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(UUID.fromString("00000000-0000-0000-0000-000000000201"), "mentor@tekno.com",
				"Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");

		MentorshipRequest first = mentorshipRequest(UUID.fromString("00000000-0000-0000-0000-000000000401"),
				requester, organization, mentor, "Roadmap help", MentorshipRequestStatus.PENDING);
		MentorshipRequest second = mentorshipRequest(UUID.fromString("00000000-0000-0000-0000-000000000402"),
				requester, organization, mentor, "Hiring strategy", MentorshipRequestStatus.ACCEPTED);

		when(mentorshipRequestRepository.findByRequesterIdOrderByCreatedAtDesc(requesterId))
				.thenReturn(List.of(first, second));

		var result = mentorshipRequestService.findAll(signedIn(requester), requesterId, null, null);

		assertThat(result).hasSize(2);
		assertThat(result.getFirst().requesterId()).isEqualTo(requesterId);
		assertThat(result.get(1).status()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
	}

	@Test
	void findAll_listsEveryRequestForTheStartup() {
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000301");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"),
				"requester@tekno.com", "Ayşe Demir", UserRole.MENTEE);
		AppUser teammate = user(UUID.fromString("00000000-0000-0000-0000-000000000102"),
				"teammate@tekno.com", "Mert Kaya", UserRole.MENTEE);
		AppUser mentor = user(UUID.fromString("00000000-0000-0000-0000-000000000201"), "mentor@tekno.com",
				"Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(organizationId, "Teknokent");

		MentorshipRequest first = mentorshipRequest(UUID.fromString("00000000-0000-0000-0000-000000000401"),
				requester, organization, mentor, "Roadmap help", MentorshipRequestStatus.PENDING);
		MentorshipRequest second = mentorshipRequest(UUID.fromString("00000000-0000-0000-0000-000000000402"),
				teammate, organization, mentor, "Hiring strategy", MentorshipRequestStatus.ACCEPTED);

		when(mentorshipRequestRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId))
				.thenReturn(List.of(first, second));

		when(startupAccessService.isTeamOrStaff(requester, organizationId)).thenReturn(true);

		var result = mentorshipRequestService.findAll(signedIn(requester), null, null, organizationId);

		assertThat(result).hasSize(2);
		assertThat(result.getFirst().organizationId()).isEqualTo(organizationId);
		assertThat(result.get(1).requesterId()).isEqualTo(teammate.getId());
	}

	@Test
	void findWorkspacePage_returnsOnlyRequestedPageOfMatchingTab() {
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000301");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		UUID pendingId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"),
				"requester@tekno.com", "Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(organizationId, "Teknokent");
		MentorshipRequest pending = mentorshipRequest(
				pendingId, requester, organization, mentor, "Roadmap", MentorshipRequestStatus.PENDING);

		when(mentorshipRequestWorkspaceQuery.findPage(
				eq(null),
				eq(organizationId),
				eq(MentorshipWorkspaceTab.REQUESTS),
				any(),
				any()))
				.thenReturn(new PageImpl<>(List.of(pending), PageRequest.of(0, 1), 2));

		when(startupAccessService.isTeamOrStaff(requester, organizationId)).thenReturn(true);

		var result = mentorshipRequestService.findWorkspacePage(signedIn(requester), null, organizationId,
				MentorshipWorkspaceTab.REQUESTS, PageRequest.of(0, 1));

		assertThat(result.content()).hasSize(1);
		assertThat(result.content().getFirst().id()).isEqualTo(pendingId);
		assertThat(result.totalElements()).isEqualTo(2);
		assertThat(result.totalPages()).isEqualTo(2);
		assertThat(result.page()).isZero();
		assertThat(result.size()).isEqualTo(1);
	}

	@Test
	void create_requiresRequesterToBeMenteeAndMentorToBeMentor() {
		UUID requesterId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000301");

		AppUser requester = user(requesterId, "requester@tekno.com", "Ayşe Demir", UserRole.MENTOR);

		when(domainLookupService.requireUser(requesterId)).thenReturn(requester);

		CreateMentorshipRequestSubmission request = new CreateMentorshipRequestSubmission(
				requesterId,
				organizationId,
				mentorId,
				"Arda Demir",
				"Product strategy",
				"We need help validating our roadmap.",
				MentorshipRequestUrgency.THIS_WEEK,
				MentorshipRequestFormat.SINGLE_MEETING,
				MeetingMode.ONLINE,
				"Need guidance",
				null, null);

		assertThatThrownBy(() -> mentorshipRequestService.create(request))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("MENTEE role");
	}

	@Test
	void create_savesRequestAndMapsResponseWhenInputsAreValid() {
		UUID requesterId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000301");
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");

		AppUser requester = user(requesterId, "requester@tekno.com", "Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(organizationId, "Teknokent");

		when(domainLookupService.requireUser(requesterId)).thenReturn(requester);
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor);
		when(domainLookupService.requireOrganization(organizationId)).thenReturn(organization);
		when(mentorshipRequestRepository.saveAndFlush(any(MentorshipRequest.class))).thenAnswer(invocation -> {
			MentorshipRequest saved = invocation.getArgument(0);
			saved.setId(requestId);
			saved.setCreatedAt(Instant.parse("2026-08-21T08:00:00Z"));
			saved.setUpdatedAt(Instant.parse("2026-08-21T08:00:00Z"));
			return saved;
		});
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());

		CreateMentorshipRequestSubmission request = new CreateMentorshipRequestSubmission(
				requesterId,
				organizationId,
				mentorId,
				"Arda Demir",
				"Product strategy",
				"We need help validating our roadmap.",
				MentorshipRequestUrgency.THIS_WEEK,
				MentorshipRequestFormat.SINGLE_MEETING,
				MeetingMode.ONLINE,
				"Need guidance",
				null, null);

		var result = mentorshipRequestService.create(request);

		assertThat(result.id()).isEqualTo(requestId);
		assertThat(result.status()).isEqualTo(MentorshipRequestStatus.PENDING);
		assertThat(result.mentorId()).isEqualTo(mentorId);
		assertThat(result.summary()).isEqualTo("We need help validating our roadmap.");
		verify(mailService).sendOptionalAfterCommit(
				argThat((AppUser to) -> "mentor@tekno.com".equals(to.getEmail())),
				eq(NotificationCategory.GENERAL),
				eq("Yeni mentorluk talebi"),
				argThat((String body) -> body.contains("Ayşe Demir")
						&& body.contains("Product strategy")));
	}

	@Test
	void decide_acceptsRequestWhenAssignedMentorConfirms() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help", MentorshipRequestStatus.PENDING);

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor);
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());
		when(meetingRepository.findNotCancelledByMentorshipRequestId(requestId)).thenReturn(List.of());

		var result = mentorshipRequestService.decide(requestId,
				new DecideMentorshipRequest(mentorId, MentorshipRequestStatus.ACCEPTED, "Let's meet",
						null));

		assertThat(result.status()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		assertThat(result.mentorMessage()).isEqualTo("Let's meet");
		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
	}

	@Test
	void decide_acceptWithoutATimeBooksTheFirstOpenTimeTheMenteePicked() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help", MentorshipRequestStatus.PENDING);
		request.setRequesterMessage("Tercih edilen saatler: …\n"
				+ "preferredSlots:2020-01-01T10:00,2099-01-05T10:00,2099-01-06T14:00");
		Instant taken = MeetingSlotTimes.parseMachineSlot("2099-01-05T10:00");
		Instant open = MeetingSlotTimes.parseMachineSlot("2099-01-06T14:00");

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor);
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());
		when(meetingRepository.findNotCancelledByMentorshipRequestId(requestId)).thenReturn(List.of());
		when(mentorSlotHolds.isTaken(mentorId, taken)).thenReturn(true);
		when(meetingRepository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

		mentorshipRequestService.decide(requestId,
				new DecideMentorshipRequest(mentorId, MentorshipRequestStatus.ACCEPTED,
						"Talebiniz kabul edildi.", null));

		verify(meetingRepository).saveAndFlush(argThat((Meeting meeting) -> open.equals(meeting.getScheduledAt())
				&& meeting.getStatus() == MeetingStatus.SCHEDULED));
		verify(mentorSlotHolds).lock(mentorId);
	}

	@Test
	void decide_acceptBooksAPickedSlotForTheSlotsOwnLength() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		request.setRequesterMessage("preferredSlots:2099-01-05T10:00");
		Instant picked = MeetingSlotTimes.parseMachineSlot("2099-01-05T10:00");
		MentorAvailabilitySlot slot = slot("00000000-0000-0000-0000-000000000911", request.getMentor(), picked);
		slot.setDurationMinutes(30);
		when(mentorAvailabilitySlotRepository.findFirstByMentorIdAndStartsAt(MENTOR_ID, picked))
				.thenReturn(Optional.of(slot));
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(meetingRepository.saveAndFlush(any(Meeting.class))).thenAnswer(call -> call.getArgument(0));
		stubResponseLookups();

		mentorshipRequestService.decide(REQUEST_ID, new DecideMentorshipRequest(MENTOR_ID,
				MentorshipRequestStatus.ACCEPTED, "Talebini kabul ettim.", null));

		ArgumentCaptor<Meeting> booked = ArgumentCaptor.forClass(Meeting.class);
		verify(meetingRepository).saveAndFlush(booked.capture());
		assertThat(booked.getValue().getScheduledAt()).isEqualTo(picked);
		assertThat(booked.getValue().getDurationMinutes()).isEqualTo(30);
	}

	@Test
	void decide_acceptingAPeerRequestWhoseTimeTheStudentHasSinceBookedElsewhereIsRefused() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		request.setSupportArea(PeerTopicCategory.ACADEMIC_DEVELOPMENT.name());
		request.setRequesterMessage("preferredSlots:2099-01-05T10:00");
		Instant picked = MeetingSlotTimes.parseMachineSlot("2099-01-05T10:00");
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		// Another peer mentor accepted the same picked hour first.
		when(peerBusyTimes.of(request.getMentor(), request.getRequester(), REQUEST_ID))
				.thenReturn(List.of(PeerBusyTimes.Busy.of(picked, 45)));

		assertThatThrownBy(() -> mentorshipRequestService.decide(REQUEST_ID, new DecideMentorshipRequest(MENTOR_ID,
				MentorshipRequestStatus.ACCEPTED, "Talebini kabul ettim.", null)))
				.isInstanceOf(ConflictException.class);
		InOrder order = inOrder(mentorSlotHolds, peerBusyTimes);
		order.verify(mentorSlotHolds).lockPair(MENTOR_ID, REQUESTER_ID);
		order.verify(peerBusyTimes).of(request.getMentor(), request.getRequester(), REQUEST_ID);
		verify(meetingRepository, never()).saveAndFlush(any());
		verify(notificationService, never()).create(any(), any(), any(), any(), any());
	}

	/** The picked time's hold ran out and the mentor has since been booked then: accepting would leave no session. */
	@Test
	void decide_acceptingAPeerRequestWhoseTimeTheMentorHasSinceBookedIsRefused() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		request.setSupportArea(PeerTopicCategory.ACADEMIC_DEVELOPMENT.name());
		request.setRequesterMessage("preferredSlots:2099-01-05T10:00");
		Instant picked = MeetingSlotTimes.parseMachineSlot("2099-01-05T10:00");
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(mentorSlotHolds.isTaken(MENTOR_ID, picked)).thenReturn(true);

		assertThatThrownBy(() -> mentorshipRequestService.decide(REQUEST_ID, new DecideMentorshipRequest(MENTOR_ID,
				MentorshipRequestStatus.ACCEPTED, "Talebini kabul ettim.", null)))
				.isInstanceOf(ConflictException.class)
				.hasMessage(Texts.forRequest("error.peerAcceptClash"));
		verify(meetingRepository, never()).saveAndFlush(any());
		verify(notificationService, never()).create(any(), any(), any(), any(), any());
	}

	/** A picked time that has passed is no clash: the match is accepted and the student books with "Randevu al". */
	@Test
	void decide_acceptingAPeerRequestWhosePickedTimeHasPassedLeavesTheSessionForTheStudentToBook() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		request.setSupportArea(PeerTopicCategory.ACADEMIC_DEVELOPMENT.name());
		request.setRequesterMessage("preferredSlots:2020-01-05T10:00");
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		stubResponseLookups();

		mentorshipRequestService.decide(REQUEST_ID, new DecideMentorshipRequest(MENTOR_ID,
				MentorshipRequestStatus.ACCEPTED, "Talebini kabul ettim.", null));

		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		verify(meetingRepository, never()).saveAndFlush(any());
	}

	@Test
	void decide_acceptingAPeerRequestWithATimeInADayTheMentorAlreadySentIsRefused() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		request.setSupportArea(PeerTopicCategory.ACADEMIC_DEVELOPMENT.name());
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		doThrow(new ConflictException("sent")).when(iskurDayLock)
				.requireMentoringOpen(MENTOR_ID, MeetingSlotTimes.parseMachineSlot("2026-01-05T10:00"));

		assertThatThrownBy(() -> mentorshipRequestService.decide(REQUEST_ID, new DecideMentorshipRequest(MENTOR_ID,
				MentorshipRequestStatus.ACCEPTED, "Görüşme saati: 2026-01-05T10:00", null)))
				.isInstanceOf(ConflictException.class).hasMessage("sent");
		verify(meetingRepository, never()).saveAndFlush(any(Meeting.class));
	}

	@Test
	void decide_acceptingAPeerRequestBooksItsTimeWhenTheStudentIsFree() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		request.setSupportArea(PeerTopicCategory.ACADEMIC_DEVELOPMENT.name());
		request.setRequesterMessage("preferredSlots:2099-01-05T10:00");
		Instant picked = MeetingSlotTimes.parseMachineSlot("2099-01-05T10:00");
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(peerBusyTimes.of(request.getMentor(), request.getRequester(), REQUEST_ID))
				.thenReturn(List.of(PeerBusyTimes.Busy.of(picked.plus(Duration.ofMinutes(45)), 45)));
		when(meetingRepository.saveAndFlush(any(Meeting.class))).thenAnswer(call -> call.getArgument(0));
		stubResponseLookups();

		mentorshipRequestService.decide(REQUEST_ID, new DecideMentorshipRequest(MENTOR_ID,
				MentorshipRequestStatus.ACCEPTED, "Talebini kabul ettim.", null));

		ArgumentCaptor<Meeting> booked = ArgumentCaptor.forClass(Meeting.class);
		verify(meetingRepository).saveAndFlush(booked.capture());
		assertThat(booked.getValue().getScheduledAt()).isEqualTo(picked);
	}

	@Test
	void decide_acceptingAFaceToFaceRequestBooksTheMentorsPlaceAndAnOnlineOneNone() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		request.setRequesterMessage("preferredSlots:2099-01-05T10:00");
		request.setMeetingMode(MeetingMode.IN_PERSON);
		when(mentorProfileService.meetingPlaceOf(MENTOR_ID)).thenReturn("Kütüphane, 2. kat");
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(meetingRepository.saveAndFlush(any(Meeting.class))).thenAnswer(call -> call.getArgument(0));
		stubResponseLookups();

		mentorshipRequestService.decide(REQUEST_ID, new DecideMentorshipRequest(MENTOR_ID,
				MentorshipRequestStatus.ACCEPTED, "Talebini kabul ettim.", null));

		ArgumentCaptor<Meeting> booked = ArgumentCaptor.forClass(Meeting.class);
		verify(meetingRepository).saveAndFlush(booked.capture());
		assertThat(booked.getValue().getPlace()).isEqualTo("Kütüphane, 2. kat");
	}

	@Test
	void decide_acceptingAFaceToFaceRequestAfterTheMentorClearedTheirPlaceBooksThePlaceItWasSentFor() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		request.setRequesterMessage("preferredSlots:2099-01-05T10:00");
		request.setMeetingMode(MeetingMode.IN_PERSON);
		request.setMeetingPlace("Kütüphane, 2. kat");
		when(mentorProfileService.meetingPlaceOf(MENTOR_ID)).thenReturn(null);
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(meetingRepository.saveAndFlush(any(Meeting.class))).thenAnswer(call -> call.getArgument(0));
		stubResponseLookups();

		mentorshipRequestService.decide(REQUEST_ID, new DecideMentorshipRequest(MENTOR_ID,
				MentorshipRequestStatus.ACCEPTED, "Talebini kabul ettim.", null));

		ArgumentCaptor<Meeting> booked = ArgumentCaptor.forClass(Meeting.class);
		verify(meetingRepository).saveAndFlush(booked.capture());
		assertThat(booked.getValue().getPlace()).isEqualTo("Kütüphane, 2. kat");
	}

	@Test
	void decide_acceptingAnOnlineRequestBooksNoPlace() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		request.setRequesterMessage("preferredSlots:2099-01-05T10:00");
		request.setMeetingMode(MeetingMode.ONLINE);
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(meetingRepository.saveAndFlush(any(Meeting.class))).thenAnswer(call -> call.getArgument(0));
		stubResponseLookups();

		mentorshipRequestService.decide(REQUEST_ID, new DecideMentorshipRequest(MENTOR_ID,
				MentorshipRequestStatus.ACCEPTED, "Talebini kabul ettim.", null));

		ArgumentCaptor<Meeting> booked = ArgumentCaptor.forClass(Meeting.class);
		verify(meetingRepository).saveAndFlush(booked.capture());
		assertThat(booked.getValue().getPlace()).isNull();
		verify(mentorProfileService, never()).meetingPlaceOf(any());
	}

	@Test
	void decide_counterProposesAlternativeSlots() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help", MentorshipRequestStatus.PENDING);
		String message = "Alternatif öneriyorum.\nproposedSlots:2099-09-12T15:00,2099-09-13T10:30";

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor);
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());

		var result = mentorshipRequestService.decide(requestId,
				new DecideMentorshipRequest(mentorId, MentorshipRequestStatus.COUNTER_PROPOSED,
						message, null));

		assertThat(result.status()).isEqualTo(MentorshipRequestStatus.COUNTER_PROPOSED);
		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.COUNTER_PROPOSED);
		assertThat(request.getMentorMessage()).contains("proposedSlots:2099-09-12T15:00");
		verify(mentorshipRequestMessageRepository).saveAndFlush(
				argThat((MentorshipRequestMessage saved) -> saved
						.getMessageType() == MentorshipRequestMessageType.MENTOR_MESSAGE));
	}

	@Test
	void decide_moreInfoSavesTheRequestedDocuments() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help", MentorshipRequestStatus.PENDING);

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor);
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());

		mentorshipRequestService.decide(requestId,
				new DecideMentorshipRequest(mentorId, MentorshipRequestStatus.MORE_INFO_REQUESTED,
						"Gelir modelinizi paylaşır mısınız?", List.of("Pitch deck")));

		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.MORE_INFO_REQUESTED);
		verify(documentRequestService).saveTitlesOnRequest(request, mentor, List.of("Pitch deck"));
	}

	@Test
	void decide_refusesAProposedTimeSoonerThanFourHours() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help", MentorshipRequestStatus.PENDING);
		String inAnHour = java.time.LocalDateTime.now(MeetingSlotTimes.APP_ZONE).plusHours(1)
				.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor);

		assertThatThrownBy(() -> mentorshipRequestService.decide(requestId,
				new DecideMentorshipRequest(mentorId, MentorshipRequestStatus.COUNTER_PROPOSED,
						"Alternatif.\nproposedSlots:" + inAnHour, null)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessage("Görüşme saati en erken 4 saat sonrası için seçilebilir.");
		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.PENDING);
	}

	@Test
	void acceptProposedSlot_acceptsWhenMenteePicksAProposedTime() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID requesterId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		AppUser requester = user(requesterId, "requester@tekno.com", "Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(UUID.fromString("00000000-0000-0000-0000-000000000201"), "mentor@tekno.com",
				"Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help", MentorshipRequestStatus.COUNTER_PROPOSED);
		request.setMentorMessage("proposedSlots:2026-09-12T15:00,2026-09-13T10:30");

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());
		when(meetingRepository.findNotCancelledByMentorshipRequestId(requestId)).thenReturn(List.of());
		when(meetingRepository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

		var result = mentorshipRequestService.acceptProposedSlot(requestId,
				new AcceptProposedSlotRequest(requesterId, "2026-09-12T15:00"));

		assertThat(result.status()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		assertThat(request.getMentorMessage()).isEqualTo("Görüşme saati: 2026-09-12T15:00");
		verify(meetingRepository).saveAndFlush(any());
	}

	@Test
	void acceptProposedSlot_aPeerMatchRefusesATimeTheStudentIsTakenAt() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID requesterId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		AppUser requester = user(requesterId, "requester@tekno.com", "Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help", MentorshipRequestStatus.COUNTER_PROPOSED);
		request.setSupportArea(PeerTopicCategory.ACADEMIC_DEVELOPMENT.name());
		request.setMentorMessage("proposedSlots:2099-09-12T15:00");
		Instant picked = MeetingSlotTimes.parseMachineSlot("2099-09-12T15:00");
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(peerBusyTimes.of(mentor, requester, requestId))
				.thenReturn(List.of(PeerBusyTimes.Busy.of(picked.minus(Duration.ofMinutes(30)), 45)));

		assertThatThrownBy(() -> mentorshipRequestService.acceptProposedSlot(requestId,
				new AcceptProposedSlotRequest(requesterId, "2099-09-12T15:00")))
				.isInstanceOf(ConflictException.class);
		verify(mentorSlotHolds).lockPair(mentorId, requesterId);
		verify(meetingRepository, never()).saveAndFlush(any());
	}

	@Test
	void reply_savesMenteeReplyAndMarksRepliedWhenMoreInfoRequested() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID requesterId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		AppUser requester = user(requesterId, "requester@tekno.com", "Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(UUID.fromString("00000000-0000-0000-0000-000000000201"), "mentor@tekno.com",
				"Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help",
				MentorshipRequestStatus.MORE_INFO_REQUESTED);

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());

		var result = mentorshipRequestService.reply(requestId,
				new ReplyToMentorshipRequest(requesterId, "Bütçemiz 50.000 TL"));

		assertThat(result.status()).isEqualTo(MentorshipRequestStatus.PENDING);
		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.PENDING);
		verify(mentorshipRequestMessageRepository).saveAndFlush(
				argThat((MentorshipRequestMessage message) -> message
						.getMessageType() == MentorshipRequestMessageType.MENTEE_REPLY
						&& message.getBody().equals("Bütçemiz 50.000 TL")));
		verify(notificationService).create(
				eq(mentor),
				eq(NotificationCategory.MESSAGE),
				eq("Ek bilgi talebinize yanıt geldi"),
				eq("Ayşe Demir yeni bir mesaj gönderdi."),
				eq("/mentor-dashboard"));
	}

	@Test
	void reply_savesMenteeMessageWithoutChangingStatusWhenAccepted() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID requesterId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		AppUser requester = user(requesterId, "requester@tekno.com", "Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(UUID.fromString("00000000-0000-0000-0000-000000000201"), "mentor@tekno.com",
				"Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help",
				MentorshipRequestStatus.ACCEPTED);

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());

		var result = mentorshipRequestService.reply(requestId,
				new ReplyToMentorshipRequest(requesterId, "Salı uygun mu?"));

		assertThat(result.status()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		verify(mentorshipRequestMessageRepository).saveAndFlush(
				argThat((MentorshipRequestMessage message) -> message
						.getMessageType() == MentorshipRequestMessageType.MENTEE_MESSAGE
						&& message.getBody().equals("Salı uygun mu?")));
		verify(notificationService).create(
				eq(mentor),
				eq(NotificationCategory.MESSAGE),
				eq("Startup'tan yeni mesaj"),
				eq("Ayşe Demir yeni bir mesaj gönderdi."),
				eq("/mentor-dashboard"));
		verify(messageMailService).sendNewMessage(mentor, "Ayşe Demir", "/mentor-dashboard");
	}

	@Test
	void reply_mailsPeerMentorWithPeerHrefAndSkipsDuplicateUnreadBatch() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000409");
		UUID requesterId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		AppUser requester = user(requesterId, "requester@tekno.com", "Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(UUID.fromString("00000000-0000-0000-0000-000000000201"), "mentor@tekno.com",
				"Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"CV desteği", MentorshipRequestStatus.ACCEPTED);
		request.setSupportArea("CAREER_INTERNSHIP");

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());
		when(mentorshipRequestMessageRepository.existsByRequestIdAndAuthorIdAndCreatedAtAfter(
				eq(requestId), eq(requesterId), any())).thenReturn(false, true);

		mentorshipRequestService.reply(requestId, new ReplyToMentorshipRequest(requesterId, "İlk mesaj"));
		mentorshipRequestService.reply(requestId, new ReplyToMentorshipRequest(requesterId, "İkinci mesaj"));

		verify(messageMailService, times(1)).sendNewMessage(mentor, "Ayşe Demir",
				"/student/peer-mentoring?as=MENTOR");
	}

	@Test
	void reply_savesMenteeMessageWhenPending() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID requesterId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		AppUser requester = user(requesterId, "requester@tekno.com", "Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(UUID.fromString("00000000-0000-0000-0000-000000000201"), "mentor@tekno.com",
				"Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help",
				MentorshipRequestStatus.PENDING);

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());

		var result = mentorshipRequestService.reply(requestId,
				new ReplyToMentorshipRequest(requesterId, "Merhaba"));

		assertThat(result.status()).isEqualTo(MentorshipRequestStatus.PENDING);
		verify(mentorshipRequestMessageRepository).saveAndFlush(
				argThat((MentorshipRequestMessage message) -> message
						.getMessageType() == MentorshipRequestMessageType.MENTEE_MESSAGE
						&& message.getBody().equals("Merhaba")));
	}

	@Test
	void postMentorMessage_savesMentorMessageWhenAccepted() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help",
				MentorshipRequestStatus.ACCEPTED);

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());

		var result = mentorshipRequestService.postMentorMessage(requestId,
				new PostMentorMessageRequest(mentorId, "Yarın 14:00 uygun mu?"));

		assertThat(result.status()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		verify(mentorshipRequestMessageRepository).saveAndFlush(
				argThat((MentorshipRequestMessage message) -> message
						.getMessageType() == MentorshipRequestMessageType.MENTOR_MESSAGE
						&& message.getBody().equals("Yarın 14:00 uygun mu?")));
		assertThat(request.getMentorReadAt()).isNotNull();
		verify(notificationService).create(
				eq(requester),
				eq(NotificationCategory.MESSAGE),
				eq("Mentorunuzdan yeni mesaj"),
				eq("Dr. Kemal Arslan yeni bir mesaj gönderdi."),
				eq("/mentor-request/status?request=" + requestId));
		verify(messageMailService).sendNewMessage(requester, "Dr. Kemal Arslan",
				"/mentor-request/status?request=" + requestId);
	}

	@Test
	void postMentorMessage_mailsPeerMenteeWithPeerHrefAndSkipsDuplicateUnreadBatch() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000410");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"CV desteği", MentorshipRequestStatus.ACCEPTED);
		request.setSupportArea("CAREER_INTERNSHIP");

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());
		when(mentorshipRequestMessageRepository.findByRequestIdAndAuthorIdAndMessageTypeAndCreatedAtAfter(
				eq(requestId), eq(mentorId), eq(MentorshipRequestMessageType.MENTOR_MESSAGE), any()))
				.thenReturn(List.of())
				.thenReturn(List.of(MentorshipRequestMessage.create(request, mentor,
						MentorshipRequestMessageType.MENTOR_MESSAGE, "Merhaba")));

		mentorshipRequestService.postMentorMessage(requestId, new PostMentorMessageRequest(mentorId, "Merhaba"));
		mentorshipRequestService.postMentorMessage(requestId, new PostMentorMessageRequest(mentorId, "Tekrar merhaba"));

		verify(messageMailService, times(1)).sendNewMessage(requester, "Dr. Kemal Arslan",
				"/student/peer-mentoring?tab=mine");
	}

	@Test
	void postMentorMessage_mailsTheMenteeAfterACounterProposalThatSentNoMail() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000411");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"CV desteği", MentorshipRequestStatus.COUNTER_PROPOSED);
		request.setSupportArea("CAREER_INTERNSHIP");

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());
		// decide() stores the counter-proposal as a MENTOR_MESSAGE and mails nobody.
		when(mentorshipRequestMessageRepository.findByRequestIdAndAuthorIdAndMessageTypeAndCreatedAtAfter(
				eq(requestId), eq(mentorId), eq(MentorshipRequestMessageType.MENTOR_MESSAGE), any()))
				.thenReturn(List.of(MentorshipRequestMessage.create(request, mentor,
						MentorshipRequestMessageType.MENTOR_MESSAGE,
						"Şu saatler uygun\nproposedSlots:2027-01-12T10:00,2027-01-13T14:00")));

		mentorshipRequestService.postMentorMessage(requestId,
				new PostMentorMessageRequest(mentorId, "Önerdiğim saatlere bakabilir misin?"));

		verify(messageMailService).sendNewMessage(requester, "Dr. Kemal Arslan",
				"/student/peer-mentoring?tab=mine");
	}

	@Test
	void postMentorMessage_rejectsProposedTimesSoTheyCannotBypassTheMailLimit() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000412");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"CV desteği", MentorshipRequestStatus.ACCEPTED);

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));

		assertThatThrownBy(() -> mentorshipRequestService.postMentorMessage(requestId,
				new PostMentorMessageRequest(mentorId, "Merhaba\n  proposedSlots:2027-01-12T10:00")))
				.isInstanceOf(InvalidRequestException.class);

		verify(mentorshipRequestMessageRepository, never()).saveAndFlush(any());
		verify(messageMailService, never()).sendNewMessage(any(), any(), any());
	}

	@Test
	void postMentorMessage_rejectsWhenMentorIsNotAssignedToRequest() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		UUID otherMentorId = UUID.fromString("00000000-0000-0000-0000-000000000999");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help",
				MentorshipRequestStatus.ACCEPTED);

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));

		assertThatThrownBy(() -> mentorshipRequestService.postMentorMessage(requestId,
				new PostMentorMessageRequest(otherMentorId, "Merhaba")))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("assigned mentor");
	}

	@Test
	void updatePlannedSessions_storesTheCountForTheAssignedMentor() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000402");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help", MentorshipRequestStatus.ACCEPTED);

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());

		var result = mentorshipRequestService.updatePlannedSessions(requestId,
				new UpdatePlannedSessionsRequest(mentorId, 6));

		assertThat(result.plannedSessionCount()).isEqualTo(6);
		assertThat(request.getPlannedSessionCount()).isEqualTo(6);
	}

	@Test
	void updatePlannedSessions_rejectsAnotherMentor() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000403");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(UUID.fromString("00000000-0000-0000-0000-000000000201"), "mentor@tekno.com",
				"Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help", MentorshipRequestStatus.ACCEPTED);

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));

		assertThatThrownBy(() -> mentorshipRequestService.updatePlannedSessions(requestId,
				new UpdatePlannedSessionsRequest(
						UUID.fromString("00000000-0000-0000-0000-000000000999"), 6)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("assigned mentor");
		assertThat(request.getPlannedSessionCount()).isNull();
	}

	@Test
	void updatePlannedSessions_rejectsARequestThatIsNotAccepted() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000404");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help", MentorshipRequestStatus.PENDING);

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));

		assertThatThrownBy(() -> mentorshipRequestService.updatePlannedSessions(requestId,
				new UpdatePlannedSessionsRequest(mentorId, 6)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("accepted");
	}

	@Test
	void postMentorMessage_savesMentorMessageWhenPending() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help",
				MentorshipRequestStatus.PENDING);

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());

		var result = mentorshipRequestService.postMentorMessage(requestId,
				new PostMentorMessageRequest(mentorId, "Merhaba"));

		assertThat(result.status()).isEqualTo(MentorshipRequestStatus.PENDING);
		verify(mentorshipRequestMessageRepository).saveAndFlush(
				argThat((MentorshipRequestMessage message) -> message
						.getMessageType() == MentorshipRequestMessageType.MENTOR_MESSAGE
						&& message.getBody().equals("Merhaba")));
	}

	@Test
	void postMentorMessage_rejectsWhenRequestIsDeclined() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"), "requester@tekno.com",
				"Ayşe Demir", UserRole.MENTEE);
		AppUser mentor = user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help",
				MentorshipRequestStatus.DECLINED);

		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));

		assertThatThrownBy(() -> mentorshipRequestService.postMentorMessage(requestId,
				new PostMentorMessageRequest(mentorId, "Merhaba")))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("open mentorship request");
	}

	@Test
	void markRead_stampsTheMentorsSideWhenTheMentorOpensTheThread() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		AppUser mentor = user(UUID.fromString("00000000-0000-0000-0000-000000000201"), "mentor@tekno.com",
				"Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"),
				"requester@tekno.com", "Ayşe Demir", UserRole.MENTEE);
		requester.setOrganization(organization);
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help", MentorshipRequestStatus.ACCEPTED);
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(domainLookupService.requireUser(mentor.getId())).thenReturn(mentor);
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);

		var result = mentorshipRequestService.markRead(requestId, mentor.getId());

		assertThat(result.mentorReadAt()).isNotNull();
		assertThat(result.menteeReadAt()).isNull();
	}

	@Test
	void markRead_letsAnyTeammateMarkTheStartupsSideRead() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		AppUser mentor = user(UUID.fromString("00000000-0000-0000-0000-000000000201"), "mentor@tekno.com",
				"Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"),
				"requester@tekno.com", "Ayşe Demir", UserRole.MENTEE);
		AppUser teammate = user(UUID.fromString("00000000-0000-0000-0000-000000000102"),
				"teammate@tekno.com", "Can Yılmaz", UserRole.MENTEE);
		requester.setOrganization(organization);
		teammate.setOrganization(organization);
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help", MentorshipRequestStatus.ACCEPTED);
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(domainLookupService.requireUser(teammate.getId())).thenReturn(teammate);
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);

		var result = mentorshipRequestService.markRead(requestId, teammate.getId());

		assertThat(result.menteeReadAt()).isNotNull();
		assertThat(result.mentorReadAt()).isNull();
	}

	@Test
	void markRead_rejectsSomeoneOutsideTheConversation() {
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		AppUser mentor = user(UUID.fromString("00000000-0000-0000-0000-000000000201"), "mentor@tekno.com",
				"Dr. Kemal Arslan", UserRole.MENTOR);
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000301"),
				"Teknokent");
		AppUser requester = user(UUID.fromString("00000000-0000-0000-0000-000000000101"),
				"requester@tekno.com", "Ayşe Demir", UserRole.MENTEE);
		AppUser outsider = user(UUID.fromString("00000000-0000-0000-0000-000000000999"),
				"outsider@tekno.com", "Başka Biri", UserRole.MENTEE);
		outsider.setOrganization(organization(UUID.fromString("00000000-0000-0000-0000-000000000399"),
				"Başka Startup"));
		MentorshipRequest request = mentorshipRequest(requestId, requester, organization, mentor,
				"Roadmap help", MentorshipRequestStatus.ACCEPTED);
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(domainLookupService.requireUser(outsider.getId())).thenReturn(outsider);

		assertThatThrownBy(() -> mentorshipRequestService.markRead(requestId, outsider.getId()))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("not part of this conversation");
		assertThat(request.getMenteeReadAt()).isNull();
	}

	// --- Withdrawing, the availability list and booking: the steps after a mentor answers ---

	private static final UUID REQUEST_ID = UUID.fromString("00000000-0000-0000-0000-000000000901");
	private static final UUID REQUESTER_ID = UUID.fromString("00000000-0000-0000-0000-000000000902");
	private static final UUID MENTOR_ID = UUID.fromString("00000000-0000-0000-0000-000000000903");

	/** The caller, as the account lookup finds them. */
	private UUID signedIn(AppUser caller) {
		when(domainLookupService.requireUser(caller.getId())).thenReturn(caller);
		return caller.getId();
	}

	private static MentorshipRequest requestIn(MentorshipRequestStatus status) {
		return mentorshipRequest(REQUEST_ID,
				user(REQUESTER_ID, "ayse@startup.com", "Ayşe Demir", UserRole.MENTEE),
				organization(UUID.fromString("00000000-0000-0000-0000-000000000904"), "GreenLoop"),
				user(MENTOR_ID, "kemal@mentor.com", "Dr. Kemal Arslan", UserRole.MENTOR),
				"Roadmap help", status);
	}

	private static MentorAvailabilitySlot slot(String id, AppUser mentor, Instant startsAt) {
		MentorAvailabilitySlot slot = new MentorAvailabilitySlot();
		slot.setId(UUID.fromString(id));
		slot.setMentor(mentor);
		slot.setStartsAt(startsAt);
		slot.setDurationMinutes(45);
		return slot;
	}

	// Building the response reads only some of these, depending on the request's status.
	private void stubResponseLookups() {
		lenient().when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(REQUEST_ID))
				.thenReturn(List.of());
		lenient().when(recommendationRunRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.empty());
		lenient().when(meetingRepository.findNotCancelledByMentorshipRequestId(REQUEST_ID)).thenReturn(List.of());
	}

	@Test
	void withdraw_letsTheRequesterTakeBackAnUnansweredRequest() {
		for (MentorshipRequestStatus status : List.of(MentorshipRequestStatus.PENDING,
				MentorshipRequestStatus.MORE_INFO_REQUESTED, MentorshipRequestStatus.COUNTER_PROPOSED)) {
			MentorshipRequest request = requestIn(status);
			when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
			when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
			stubResponseLookups();

			var result = mentorshipRequestService.withdraw(REQUEST_ID,
					new WithdrawMentorshipRequest(REQUESTER_ID));

			assertThat(result.status()).isEqualTo(MentorshipRequestStatus.WITHDRAWN);
		}
	}

	@Test
	void withdraw_rejectsAnyoneButTheRequester() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.PENDING);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));

		assertThatThrownBy(() -> mentorshipRequestService.withdraw(REQUEST_ID,
				new WithdrawMentorshipRequest(MENTOR_ID)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("Only the requester");
		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.PENDING);
	}

	@Test
	void withdraw_rejectsARequestTheMentorAlreadyAnswered() {
		for (MentorshipRequestStatus status : List.of(MentorshipRequestStatus.ACCEPTED,
				MentorshipRequestStatus.DECLINED, MentorshipRequestStatus.WITHDRAWN)) {
			MentorshipRequest request = requestIn(status);
			when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));

			assertThatThrownBy(() -> mentorshipRequestService.withdraw(REQUEST_ID,
					new WithdrawMentorshipRequest(REQUESTER_ID)))
					.isInstanceOf(InvalidRequestException.class)
					.hasMessageContaining("unanswered");
			assertThat(request.getStatus()).isEqualTo(status);
		}
	}

	@Test
	void findAvailability_isClosedUntilTheMentorAccepts() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.PENDING);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		UUID mentor = signedIn(request.getMentor());

		assertThatThrownBy(() -> mentorshipRequestService.findAvailability(REQUEST_ID, mentor))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessage(Texts.forRequest("error.sessionNeedsAcceptedRequest"));
	}

	@Test
	void findAvailability_offersOnlyTheMentorsFreeSlotsNotBookedOrHeld() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		Instant free = Instant.now().plus(Duration.ofDays(2));
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(mentorSlotHolds.freeSlots(MENTOR_ID)).thenReturn(List.of(
				slot("00000000-0000-0000-0000-000000000911", request.getMentor(), free)));

		var slots = mentorshipRequestService.findAvailability(REQUEST_ID, signedIn(request.getMentor()));

		assertThat(slots).extracting(item -> item.startsAt()).containsExactly(free);
	}

	@Test
	void findAvailability_aPeerMatchLeavesOutTimesEitherStudentIsTaken() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		request.setSupportArea(PeerTopicCategory.ACADEMIC_DEVELOPMENT.name());
		Instant free = Instant.now().plus(Duration.ofDays(2));
		Instant taken = free.plus(Duration.ofDays(1));
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(mentorSlotHolds.freeSlots(MENTOR_ID)).thenReturn(List.of(
				slot("00000000-0000-0000-0000-000000000911", request.getMentor(), free),
				slot("00000000-0000-0000-0000-000000000912", request.getMentor(), taken)));
		when(peerBusyTimes.of(request.getMentor(), request.getRequester(), REQUEST_ID))
				.thenReturn(List.of(PeerBusyTimes.Busy.of(taken.plus(Duration.ofMinutes(15)), 45)));

		var slots = mentorshipRequestService.findAvailability(REQUEST_ID, signedIn(request.getMentor()));

		assertThat(slots).extracting(item -> item.startsAt()).containsExactly(free);
	}

	@Test
	void scheduleMeeting_booksTheChosenSlotAndTellsTheMentor() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		Instant startsAt = Instant.now().plus(Duration.ofDays(2));
		MentorAvailabilitySlot chosen = slot("00000000-0000-0000-0000-000000000911", request.getMentor(),
				startsAt);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(meetingRepository.findNotCancelledByMentorshipRequestId(REQUEST_ID)).thenReturn(List.of());
		when(mentorAvailabilitySlotRepository.findById(chosen.getId())).thenReturn(Optional.of(chosen));
		when(mentorSlotHolds.isTaken(MENTOR_ID, startsAt)).thenReturn(false);
		when(meetingRepository.saveAndFlush(any(Meeting.class))).thenAnswer(call -> call.getArgument(0));

		var meeting = mentorshipRequestService.scheduleMeeting(REQUEST_ID,
				new ScheduleMentorshipRequest(REQUESTER_ID, chosen.getId()));

		// Locked before the check, like a peer request taking a time.
		InOrder order = inOrder(mentorSlotHolds);
		order.verify(mentorSlotHolds).lock(MENTOR_ID);
		order.verify(mentorSlotHolds).isTaken(MENTOR_ID, startsAt);
		// Not a peer match: the student's other sessions are not its concern.
		verifyNoInteractions(peerBusyTimes);
		assertThat(meeting.scheduledAt()).isEqualTo(startsAt);
		assertThat(meeting.durationMinutes()).isEqualTo(45);
		assertThat(meeting.status()).isEqualTo(MeetingStatus.SCHEDULED);
		verify(notificationService).create(eq(request.getMentor()), eq(NotificationCategory.MEETING_CHANGE),
				any(), any(), eq("/mentor-dashboard/calendar"));
	}

	@Test
	void scheduleMeeting_aPeerMatchLocksBothStudentsAndRefusesATimeEitherIsTaken() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		request.setSupportArea(PeerTopicCategory.ACADEMIC_DEVELOPMENT.name());
		Instant startsAt = Instant.now().plus(Duration.ofDays(2));
		MentorAvailabilitySlot chosen = slot("00000000-0000-0000-0000-000000000911", request.getMentor(),
				startsAt);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(meetingRepository.findNotCancelledByMentorshipRequestId(REQUEST_ID)).thenReturn(List.of());
		when(mentorAvailabilitySlotRepository.findById(chosen.getId())).thenReturn(Optional.of(chosen));
		when(mentorSlotHolds.isTaken(MENTOR_ID, startsAt)).thenReturn(false);
		// The student's session with another peer mentor, confirmed for the same hour.
		when(peerBusyTimes.of(request.getMentor(), request.getRequester(), REQUEST_ID))
				.thenReturn(List.of(PeerBusyTimes.Busy.of(startsAt.minus(Duration.ofMinutes(15)), 45)));

		assertThatThrownBy(() -> mentorshipRequestService.scheduleMeeting(REQUEST_ID,
				new ScheduleMentorshipRequest(REQUESTER_ID, chosen.getId())))
				.isInstanceOf(ConflictException.class);
		InOrder order = inOrder(mentorSlotHolds, peerBusyTimes);
		order.verify(mentorSlotHolds).lockPair(MENTOR_ID, REQUESTER_ID);
		order.verify(peerBusyTimes).of(request.getMentor(), request.getRequester(), REQUEST_ID);
		verify(mentorSlotHolds, never()).lock(any());
		verify(meetingRepository, never()).saveAndFlush(any());
	}

	@Test
	void scheduleMeeting_aPeerMatchBooksATimeBothStudentsHaveFree() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		request.setSupportArea(PeerTopicCategory.ACADEMIC_DEVELOPMENT.name());
		Instant startsAt = Instant.now().plus(Duration.ofDays(2));
		MentorAvailabilitySlot chosen = slot("00000000-0000-0000-0000-000000000911", request.getMentor(),
				startsAt);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(meetingRepository.findNotCancelledByMentorshipRequestId(REQUEST_ID)).thenReturn(List.of());
		when(mentorAvailabilitySlotRepository.findById(chosen.getId())).thenReturn(Optional.of(chosen));
		when(mentorSlotHolds.isTaken(MENTOR_ID, startsAt)).thenReturn(false);
		// Ends as the chosen time starts: no overlap.
		when(peerBusyTimes.of(request.getMentor(), request.getRequester(), REQUEST_ID))
				.thenReturn(List.of(PeerBusyTimes.Busy.of(startsAt.minus(Duration.ofMinutes(45)), 45)));
		when(meetingRepository.saveAndFlush(any(Meeting.class))).thenAnswer(call -> call.getArgument(0));

		var meeting = mentorshipRequestService.scheduleMeeting(REQUEST_ID,
				new ScheduleMentorshipRequest(REQUESTER_ID, chosen.getId()));

		assertThat(meeting.scheduledAt()).isEqualTo(startsAt);
		verify(mentorSlotHolds).lockPair(MENTOR_ID, REQUESTER_ID);
	}

	/** Many sessions per match: once the earlier ones are over or cancelled, the student books the next one. */
	@Test
	void scheduleMeeting_aPeerMatchBooksItsNextSessionOnceTheEarlierOnesArePastOrCancelled() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		request.setSupportArea(PeerTopicCategory.ACADEMIC_DEVELOPMENT.name());
		Instant startsAt = Instant.now().plus(Duration.ofDays(2));
		MentorAvailabilitySlot chosen = slot("00000000-0000-0000-0000-000000000911", request.getMentor(),
				startsAt);
		Meeting cancelled = Meeting.forMentorshipRequest(request, Instant.now().plus(Duration.ofDays(1)), 45);
		cancelled.setStatus(MeetingStatus.CANCELLED);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(meetingRepository.findNotCancelledByMentorshipRequestId(REQUEST_ID)).thenReturn(List.of(
				Meeting.forMentorshipRequest(request, Instant.now().minus(Duration.ofDays(14)), 45),
				Meeting.forMentorshipRequest(request, Instant.now().minus(Duration.ofDays(7)), 45),
				cancelled));
		when(mentorAvailabilitySlotRepository.findById(chosen.getId())).thenReturn(Optional.of(chosen));
		when(mentorSlotHolds.isTaken(MENTOR_ID, startsAt)).thenReturn(false);
		when(peerBusyTimes.of(request.getMentor(), request.getRequester(), REQUEST_ID)).thenReturn(List.of());
		when(meetingRepository.saveAndFlush(any(Meeting.class))).thenAnswer(call -> call.getArgument(0));

		var meeting = mentorshipRequestService.scheduleMeeting(REQUEST_ID,
				new ScheduleMentorshipRequest(REQUESTER_ID, chosen.getId()));

		assertThat(meeting.scheduledAt()).isEqualTo(startsAt);
		verify(meetingRepository).saveAndFlush(any(Meeting.class));
	}

	@Test
	void scheduleMeeting_aFaceToFaceFollowUpTakesTheMentorsPlace() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		request.setMeetingMode(MeetingMode.IN_PERSON);
		Instant startsAt = Instant.now().plus(Duration.ofDays(2));
		MentorAvailabilitySlot chosen = slot("00000000-0000-0000-0000-000000000911", request.getMentor(),
				startsAt);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(meetingRepository.findNotCancelledByMentorshipRequestId(REQUEST_ID)).thenReturn(List.of());
		when(mentorAvailabilitySlotRepository.findById(chosen.getId())).thenReturn(Optional.of(chosen));
		when(mentorProfileService.meetingPlaceOf(MENTOR_ID)).thenReturn("B-204");
		when(meetingRepository.saveAndFlush(any(Meeting.class))).thenAnswer(call -> call.getArgument(0));

		mentorshipRequestService.scheduleMeeting(REQUEST_ID,
				new ScheduleMentorshipRequest(REQUESTER_ID, chosen.getId()));

		ArgumentCaptor<Meeting> booked = ArgumentCaptor.forClass(Meeting.class);
		verify(meetingRepository).saveAndFlush(booked.capture());
		assertThat(booked.getValue().getPlace()).isEqualTo("B-204");
	}

	@Test
	void scheduleMeeting_refusesAnyoneButTheRequesterOrBeforeAcceptance() {
		when(mentorshipRequestRepository.findById(REQUEST_ID))
				.thenReturn(Optional.of(requestIn(MentorshipRequestStatus.ACCEPTED)));
		assertThatThrownBy(() -> mentorshipRequestService.scheduleMeeting(REQUEST_ID,
				new ScheduleMentorshipRequest(MENTOR_ID, UUID.randomUUID())))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessage(Texts.forRequest("error.sessionBookOnlyRequester"));

		when(mentorshipRequestRepository.findById(REQUEST_ID))
				.thenReturn(Optional.of(requestIn(MentorshipRequestStatus.PENDING)));
		assertThatThrownBy(() -> mentorshipRequestService.scheduleMeeting(REQUEST_ID,
				new ScheduleMentorshipRequest(REQUESTER_ID, UUID.randomUUID())))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessage(Texts.forRequest("error.sessionNeedsAcceptedRequest"));
		verify(meetingRepository, never()).saveAndFlush(any());
	}

	@Test
	void scheduleMeeting_waitsWhileATimeProposedForThePeerMatchIsPendingReadUnderTheLock() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(meetingRepository.findNotCancelledByMentorshipRequestId(REQUEST_ID)).thenReturn(List.of());
		when(mentorshipRequestRepository.findStatusById(REQUEST_ID))
				.thenReturn(Optional.of(MentorshipRequestStatus.ACCEPTED));
		when(meetingProposalRepository.existsByMentorshipRequestIdAndStatusAndScheduledAtAfter(eq(REQUEST_ID),
				eq(MeetingProposalStatus.PENDING), any())).thenReturn(true);

		assertThatThrownBy(() -> mentorshipRequestService.scheduleMeeting(REQUEST_ID,
				new ScheduleMentorshipRequest(REQUESTER_ID, UUID.randomUUID())))
				.isInstanceOf(ConflictException.class);
		InOrder order = inOrder(mentorSlotHolds, meetingProposalRepository);
		order.verify(mentorSlotHolds).lock(request.getMentor().getId());
		order.verify(meetingProposalRepository).existsByMentorshipRequestIdAndStatusAndScheduledAtAfter(eq(REQUEST_ID),
				eq(MeetingProposalStatus.PENDING), any());
		verify(meetingRepository, never()).saveAndFlush(any());
	}

	@Test
	void scheduleMeeting_refusesOnceTheMentoringWasEndedWhileItWaitedForTheLock() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(meetingRepository.findNotCancelledByMentorshipRequestId(REQUEST_ID)).thenReturn(List.of());
		when(mentorshipRequestRepository.findStatusById(REQUEST_ID))
				.thenReturn(Optional.of(MentorshipRequestStatus.CANCELLED));

		assertThatThrownBy(() -> mentorshipRequestService.scheduleMeeting(REQUEST_ID,
				new ScheduleMentorshipRequest(REQUESTER_ID, UUID.randomUUID())))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessage(Texts.forRequest("error.sessionNeedsAcceptedRequest"));
		verify(meetingRepository, never()).saveAndFlush(any());
	}

	/** A session booked while this waited for the lock (a second tab, a confirmed proposal) counts by then. */
	@Test
	void scheduleMeeting_refusesANewSessionWhileOneIsAheadReadUnderTheLock() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(meetingRepository.findNotCancelledByMentorshipRequestId(REQUEST_ID)).thenReturn(List.of(
				Meeting.forMentorshipRequest(request, Instant.now().minus(Duration.ofDays(7)), 45),
				Meeting.forMentorshipRequest(request, slot("00000000-0000-0000-0000-000000000911",
						request.getMentor(), Instant.now().plus(Duration.ofDays(1))))));

		assertThatThrownBy(() -> mentorshipRequestService.scheduleMeeting(REQUEST_ID,
				new ScheduleMentorshipRequest(REQUESTER_ID, UUID.randomUUID())))
				.isInstanceOf(ConflictException.class)
				.hasMessage(Texts.forRequest("error.peerSessionAlreadyBooked"));
		InOrder order = inOrder(mentorSlotHolds, meetingRepository);
		order.verify(mentorSlotHolds).lock(request.getMentor().getId());
		order.verify(meetingRepository).findNotCancelledByMentorshipRequestId(REQUEST_ID);
		verify(meetingRepository, never()).saveAndFlush(any());
	}

	/** The session still running counts as ahead until it ends: the next one waits for it. */
	@Test
	void scheduleMeeting_refusesANewSessionWhileTheCurrentOneIsStillRunning() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(meetingRepository.findNotCancelledByMentorshipRequestId(REQUEST_ID)).thenReturn(List.of(
				Meeting.forMentorshipRequest(request, Instant.now().minus(Duration.ofMinutes(10)), 45)));

		assertThatThrownBy(() -> mentorshipRequestService.scheduleMeeting(REQUEST_ID,
				new ScheduleMentorshipRequest(REQUESTER_ID, UUID.randomUUID())))
				.isInstanceOf(ConflictException.class)
				.hasMessage(Texts.forRequest("error.peerSessionAlreadyBooked"));
		verify(meetingRepository, never()).saveAndFlush(any());
	}

	@Test
	void scheduleMeeting_refusesAnotherMentorsSlot() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		AppUser otherMentor = user(UUID.fromString("00000000-0000-0000-0000-000000000920"), "x@mentor.com",
				"Another Mentor", UserRole.MENTOR);
		MentorAvailabilitySlot foreign = slot("00000000-0000-0000-0000-000000000911", otherMentor,
				Instant.now().plus(Duration.ofDays(2)));
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(meetingRepository.findNotCancelledByMentorshipRequestId(REQUEST_ID)).thenReturn(List.of());
		when(mentorAvailabilitySlotRepository.findById(foreign.getId())).thenReturn(Optional.of(foreign));

		assertThatThrownBy(() -> mentorshipRequestService.scheduleMeeting(REQUEST_ID,
				new ScheduleMentorshipRequest(REQUESTER_ID, foreign.getId())))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessage(Texts.forRequest("error.peerSlotUnavailable"));
	}

	// Mentors are promised at least the booking lead time before a meeting starts.
	@Test
	void scheduleMeeting_refusesASlotThatStartsTooSoon() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		MentorAvailabilitySlot soon = slot("00000000-0000-0000-0000-000000000911", request.getMentor(),
				Instant.now().plus(Duration.ofMinutes(30)));
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(meetingRepository.findNotCancelledByMentorshipRequestId(REQUEST_ID)).thenReturn(List.of());
		when(mentorAvailabilitySlotRepository.findById(soon.getId())).thenReturn(Optional.of(soon));

		assertThatThrownBy(() -> mentorshipRequestService.scheduleMeeting(REQUEST_ID,
				new ScheduleMentorshipRequest(REQUESTER_ID, soon.getId())))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessage(Texts.forRequest("error.slotTooSoon"));
		verify(meetingRepository, never()).saveAndFlush(any());
	}

	@Test
	void scheduleMeeting_refusesASlotSomeoneElseJustBookedOrHolds() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		Instant startsAt = Instant.now().plus(Duration.ofDays(2));
		MentorAvailabilitySlot taken = slot("00000000-0000-0000-0000-000000000911", request.getMentor(),
				startsAt);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(meetingRepository.findNotCancelledByMentorshipRequestId(REQUEST_ID)).thenReturn(List.of());
		when(mentorAvailabilitySlotRepository.findById(taken.getId())).thenReturn(Optional.of(taken));
		when(mentorSlotHolds.isTaken(MENTOR_ID, startsAt)).thenReturn(true);

		assertThatThrownBy(() -> mentorshipRequestService.scheduleMeeting(REQUEST_ID,
				new ScheduleMentorshipRequest(REQUESTER_ID, taken.getId())))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessage(Texts.forRequest("error.peerSlotUnavailable"));
		verify(meetingRepository, never()).saveAndFlush(any());
	}

	private static MentorshipRequest mentorshipRequest(UUID id, AppUser requester, Organization organization,
			AppUser mentor,
			String summary, MentorshipRequestStatus status) {
		MentorshipRequest request = new MentorshipRequest();
		request.setId(id);
		request.setRequester(requester);
		request.setOrganization(organization);
		request.setMentor(mentor);
		request.setRequestedForName("Arda Demir");
		request.setSupportArea("Product strategy");
		request.setSummary(summary);
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(status);
		request.setRequesterMessage("Need guidance");
		request.setCreatedAt(Instant.parse("2026-08-21T08:00:00Z"));
		request.setUpdatedAt(Instant.parse("2026-08-21T08:01:00Z"));
		return request;
	}

	private static Organization organization(UUID id, String name) {
		Organization organization = new Organization();
		organization.setId(id);
		organization.setName(name);
		return organization;
	}

	private static AppUser user(UUID id, String email, String fullName, UserRole role) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setEmail(email);
		user.setFullName(fullName);
		user.setRole(role);
		return user;
	}

	@Test
	void create_refusesAMentorOutsideTheMenteesProgram() {
		UUID requesterId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000301");
		UUID programId = UUID.fromString("00000000-0000-0000-0000-0000000005a1");
		Organization organization = organization(organizationId, "Teknokent");
		when(domainLookupService.requireUser(requesterId))
				.thenReturn(user(requesterId, "requester@tekno.com", "Ayşe Demir", UserRole.MENTEE));
		when(domainLookupService.requireUser(mentorId))
				.thenReturn(user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR));
		when(domainLookupService.requireOrganization(organizationId)).thenReturn(organization);
		when(menteeProgramService.programOf(organization)).thenReturn(Optional.of(programId));
		when(menteeProgramService.acceptedMentorIds(programId)).thenReturn(Set.of(UUID.randomUUID()));

		assertThatThrownBy(() -> mentorshipRequestService.create(
				submission(requesterId, organizationId, mentorId)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("mentor havuzunda değil");
		verify(mentorshipRequestRepository, never()).saveAndFlush(any());
	}

	@Test
	void create_recordsTheMenteesProgramOnTheRequest() {
		UUID requesterId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000301");
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		Program program = new Program();
		program.setId(UUID.fromString("00000000-0000-0000-0000-0000000005a1"));
		program.setName("METU BİGG 2026");
		Organization organization = organization(organizationId, "Teknokent");
		when(domainLookupService.requireUser(requesterId))
				.thenReturn(user(requesterId, "requester@tekno.com", "Ayşe Demir", UserRole.MENTEE));
		when(domainLookupService.requireUser(mentorId))
				.thenReturn(user(mentorId, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR));
		when(domainLookupService.requireOrganization(organizationId)).thenReturn(organization);
		when(menteeProgramService.programOf(organization)).thenReturn(Optional.of(program.getId()));
		when(menteeProgramService.acceptedMentorIds(program.getId())).thenReturn(Set.of(mentorId));
		when(programRepository.findById(program.getId())).thenReturn(Optional.of(program));
		when(mentorshipRequestRepository.saveAndFlush(any(MentorshipRequest.class))).thenAnswer(invocation -> {
			MentorshipRequest saved = invocation.getArgument(0);
			saved.setId(requestId);
			return saved;
		});
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(requestId))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(requestId)).thenReturn(Optional.empty());

		var result = mentorshipRequestService.create(submission(requesterId, organizationId, mentorId));

		assertThat(result.programId()).isEqualTo(program.getId());
		assertThat(result.programName()).isEqualTo("METU BİGG 2026");
	}

	private static CreateMentorshipRequestSubmission submission(UUID requesterId, UUID organizationId,
			UUID mentorId) {
		return new CreateMentorshipRequestSubmission(requesterId, organizationId, mentorId, "Arda Demir",
				"Product strategy", "We need help validating our roadmap.",
				MentorshipRequestUrgency.THIS_WEEK, MentorshipRequestFormat.SINGLE_MEETING,
				MeetingMode.ONLINE, "Need guidance", null, null);
	}

	// --- Lists and single lookups ---

	@Test
	void findAll_listsEveryRequestSentToAMentor() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.PENDING);
		when(mentorshipRequestRepository.findByMentorIdOrderByCreatedAtDesc(MENTOR_ID))
				.thenReturn(List.of(request));

		var result = mentorshipRequestService.findAll(signedIn(request.getMentor()), null, MENTOR_ID, null);

		assertThat(result).extracting(item -> item.id()).containsExactly(REQUEST_ID);
		assertThat(result.getFirst().mentorId()).isEqualTo(MENTOR_ID);
	}

	@Test
	void findAll_anEmptyListAsksForNoMessagesOrSnapshots() {
		when(mentorshipRequestRepository.findByMentorIdOrderByCreatedAtDesc(MENTOR_ID)).thenReturn(List.of());

		UUID mentor = signedIn(requestIn(MentorshipRequestStatus.PENDING).getMentor());
		assertThat(mentorshipRequestService.findAll(mentor, null, MENTOR_ID, null)).isEmpty();

		verifyNoInteractions(mentorshipRequestMessageRepository, recommendationRunRepository);
	}

	@Test
	void findWorkspacePage_asksForNewestFirstUnlessTheCallerSendsASort() {
		when(mentorshipRequestWorkspaceQuery.findPage(any(), any(), any(), any(), any()))
				.thenAnswer(call -> Page.empty(call.getArgument(3)));
		UUID mentor = signedIn(requestIn(MentorshipRequestStatus.PENDING).getMentor());

		mentorshipRequestService.findWorkspacePage(mentor, MENTOR_ID, null, MentorshipWorkspaceTab.ACTIVE,
				PageRequest.of(2, 5));
		mentorshipRequestService.findWorkspacePage(mentor, MENTOR_ID, null, MentorshipWorkspaceTab.ACTIVE,
				PageRequest.of(0, 5, Sort.by("updatedAt")));

		ArgumentCaptor<Pageable> asked = ArgumentCaptor.forClass(Pageable.class);
		verify(mentorshipRequestWorkspaceQuery, times(2)).findPage(eq(MENTOR_ID), isNull(),
				eq(MentorshipWorkspaceTab.ACTIVE), asked.capture(), any());
		assertThat(asked.getAllValues().getFirst())
				.isEqualTo(PageRequest.of(2, 5, Sort.by(Sort.Direction.DESC, "createdAt")));
		assertThat(asked.getAllValues().get(1).getSort()).isEqualTo(Sort.by("updatedAt"));
	}

	@Test
	void findById_returnsTheRequestWithItsConversation() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.MORE_INFO_REQUESTED);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(REQUEST_ID))
				.thenReturn(List.of(MentorshipRequestMessage.create(request, request.getMentor(),
						MentorshipRequestMessageType.MENTOR_QUESTION, "Gelir modeliniz nedir?")));
		when(recommendationRunRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.empty());

		when(domainLookupService.requireUser(request.getMentor().getId())).thenReturn(request.getMentor());

		var result = mentorshipRequestService.findById(REQUEST_ID, request.getMentor().getId());

		assertThat(result.id()).isEqualTo(REQUEST_ID);
		assertThat(result.messages()).extracting(message -> message.body())
				.containsExactly("Gelir modeliniz nedir?");
		assertThat(result.recommendationSnapshot()).isNull();
	}

	@Test
	void findById_reportsARequestThatDoesNotExist() {
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> mentorshipRequestService.findById(REQUEST_ID, UUID.randomUUID()))
				.isInstanceOf(ResourceNotFoundException.class)
				.hasMessageContaining(REQUEST_ID.toString());
	}

	@Test
	void findAlternatives_offersEveryOtherMentorToAStartupOutsideAnyProgram() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.DECLINED);
		MentorProfileResponse other = mentorProfile(UUID.fromString("00000000-0000-0000-0000-000000000931"),
				"Selin Aksoy");
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(mentorProfileService.findAllExcept(MENTOR_ID)).thenReturn(List.of(other));
		UUID caller = signedIn(request.getMentor());
		when(mentorEmailAccess.asSeenBy(caller, List.of(other))).thenReturn(List.of(other.withoutEmail()));

		assertThat(mentorshipRequestService.findAlternatives(REQUEST_ID, caller))
				.containsExactly(other.withoutEmail());
		verifyNoInteractions(menteeProgramService);
	}

	@Test
	void findAlternatives_staysInsideTheProgramsMentorPool() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.DECLINED);
		Program program = new Program();
		program.setId(UUID.fromString("00000000-0000-0000-0000-0000000009a1"));
		request.setProgram(program);
		UUID poolMentorId = UUID.fromString("00000000-0000-0000-0000-000000000931");
		MentorProfileResponse inPool = mentorProfile(poolMentorId, "Selin Aksoy");
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(menteeProgramService.acceptedMentorIds(program.getId())).thenReturn(Set.of(MENTOR_ID, poolMentorId));
		when(mentorProfileService.findAmongExcept(Set.of(MENTOR_ID, poolMentorId), MENTOR_ID))
				.thenReturn(List.of(inPool));
		UUID caller = signedIn(request.getMentor());
		when(mentorEmailAccess.asSeenBy(caller, List.of(inPool))).thenReturn(List.of(inPool.withoutEmail()));

		assertThat(mentorshipRequestService.findAlternatives(REQUEST_ID, caller))
				.containsExactly(inPool.withoutEmail());
		verify(mentorProfileService, never()).findAllExcept(any());
	}

	// --- Creating: who may ask whom, and the recommendation the mentee chose from ---

	private static final UUID NEW_REQUEST_ID = UUID.fromString("00000000-0000-0000-0000-000000000941");
	private static final UUID ORGANIZATION_ID = UUID.fromString("00000000-0000-0000-0000-000000000904");
	private static final UUID OTHER_MENTOR_ID = UUID.fromString("00000000-0000-0000-0000-000000000931");

	private static CreateMentorshipRequestSubmission submissionWith(String requesterMessage,
			RecommendationSnapshotSubmission snapshot) {
		return new CreateMentorshipRequestSubmission(REQUESTER_ID, ORGANIZATION_ID, MENTOR_ID, "Arda Demir",
				"Product strategy", "We need help validating our roadmap.", MentorshipRequestUrgency.THIS_WEEK,
				MentorshipRequestFormat.SINGLE_MEETING, MeetingMode.ONLINE, requesterMessage, snapshot, null);
	}

	private static MentorProfileResponse mentorProfile(UUID id, String fullName, MentorEvidenceResponse... evidence) {
		return new MentorProfileResponse(id, fullName, "mentor@tekno.com", "KA", "CTO", "Acme", "", "", "", "", "",
				"", "", "", "", List.of(), List.of(), List.of(evidence));
	}

	private static RecommendationItemSubmission recommended(UUID mentorId, int rank, boolean selected,
			RecommendationEvidenceSubmission... evidence) {
		return new RecommendationItemSubmission(mentorId, rank, selected, "Name the client sent",
				"Title the client sent", "Company the client sent", List.of(" Fintech deneyimi ", "Fintech deneyimi"),
				List.of(evidence));
	}

	private static RecommendationSnapshotSubmission snapshot(RecommendationItemSubmission... recommendations) {
		return new RecommendationSnapshotSubmission("hybrid", "matcher-v2", Instant.parse("2026-08-20T09:00:00Z"),
				"GreenLoop", "Enerji", "MVP", "Akıllı sayaçlar", List.of("IoT"), List.of(recommendations));
	}

	// Everything create() reads before it looks at the recommendation snapshot.
	private AppUser stubCreationUpToTheSave() {
		AppUser mentor = user(MENTOR_ID, "kemal@mentor.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		when(domainLookupService.requireUser(REQUESTER_ID))
				.thenReturn(user(REQUESTER_ID, "ayse@startup.com", "Ayşe Demir", UserRole.MENTEE));
		when(domainLookupService.requireUser(MENTOR_ID)).thenReturn(mentor);
		when(domainLookupService.requireOrganization(ORGANIZATION_ID))
				.thenReturn(organization(ORGANIZATION_ID, "GreenLoop"));
		when(mentorshipRequestRepository.saveAndFlush(any(MentorshipRequest.class))).thenAnswer(invocation -> {
			MentorshipRequest saved = invocation.getArgument(0);
			saved.setId(NEW_REQUEST_ID);
			return saved;
		});
		return mentor;
	}

	private void assertSnapshotIsRefused(RecommendationSnapshotSubmission snapshot, String reason) {
		assertThatThrownBy(() -> mentorshipRequestService.create(submissionWith("Need guidance", snapshot)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining(reason);
		verify(recommendationRunRepository, never()).saveAndFlush(any());
		verifyNoInteractions(notificationService, mailService);
	}

	@Test
	void create_refusesSomeoneWhoIsNotAMentor() {
		when(domainLookupService.requireUser(REQUESTER_ID))
				.thenReturn(user(REQUESTER_ID, "ayse@startup.com", "Ayşe Demir", UserRole.MENTEE));
		when(domainLookupService.requireUser(MENTOR_ID))
				.thenReturn(user(MENTOR_ID, "kemal@mentor.com", "Dr. Kemal Arslan", UserRole.COORDINATOR));

		assertThatThrownBy(() -> mentorshipRequestService.create(submissionWith("Need guidance", null)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("MENTOR role");
		verify(mentorshipRequestRepository, never()).saveAndFlush(any());
	}

	@Test
	void create_refusesAPreferredTimeInsideTheBookingLeadTime() {
		String inAnHour = MeetingSlotTimes.formatMachineSlot(Instant.now().plus(Duration.ofHours(1)));
		when(domainLookupService.requireUser(REQUESTER_ID))
				.thenReturn(user(REQUESTER_ID, "ayse@startup.com", "Ayşe Demir", UserRole.MENTEE));
		when(domainLookupService.requireUser(MENTOR_ID))
				.thenReturn(user(MENTOR_ID, "kemal@mentor.com", "Dr. Kemal Arslan", UserRole.MENTOR));

		assertThatThrownBy(() -> mentorshipRequestService.create(
				submissionWith("Tercih edilen saatler\npreferredSlots:2099-01-05T10:00," + inAnHour, null)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessage(Texts.forRequest("error.slotTooSoon"));
		verify(mentorshipRequestRepository, never()).saveAndFlush(any());
	}

	@Test
	void create_refusesAStartupThatIsNotApproved() {
		for (UserAccountStatus status : List.of(UserAccountStatus.PENDING, UserAccountStatus.REJECTED)) {
			Organization waiting = organization(ORGANIZATION_ID, "GreenLoop");
			waiting.setApprovalStatus(status);
			when(domainLookupService.requireUser(REQUESTER_ID))
					.thenReturn(user(REQUESTER_ID, "ayse@startup.com", "Ayşe Demir", UserRole.MENTEE));
			when(domainLookupService.requireUser(MENTOR_ID))
					.thenReturn(user(MENTOR_ID, "kemal@mentor.com", "Dr. Kemal Arslan", UserRole.MENTOR));
			when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(waiting);

			assertThatThrownBy(() -> mentorshipRequestService.create(submissionWith("Need guidance", null)))
					.isInstanceOf(InvalidRequestException.class)
					.hasMessage(Texts.forRequest("error.startupNotApproved"));
		}
		verify(mentorshipRequestRepository, never()).saveAndFlush(any());
	}

	@Test
	void create_tellsTheMentorInAppAboutTheNewRequest() {
		AppUser mentor = stubCreationUpToTheSave();
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(NEW_REQUEST_ID))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(NEW_REQUEST_ID)).thenReturn(Optional.empty());

		mentorshipRequestService.create(submissionWith("Need guidance", null));

		verify(notificationService).create(eq(mentor), eq(Texts.get(mentor, "notification.newRequest.title")),
				argThat((String body) -> body.contains("Ayşe Demir") && body.contains("Product strategy")),
				eq("/mentor-dashboard"));
		verify(recommendationRunRepository, never()).saveAndFlush(any());
	}

	// A peer request stores its category's code; the mentor's notification names the category instead.
	@Test
	void create_namesAPeerRequestsCategoryInTheNotificationNotItsCode() {
		AppUser mentor = stubCreationUpToTheSave();
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(NEW_REQUEST_ID))
				.thenReturn(List.of());

		mentorshipRequestService.create(new CreateMentorshipRequestSubmission(REQUESTER_ID, ORGANIZATION_ID,
				MENTOR_ID, "Arda Demir", "CAREER_INTERNSHIP", "Staj başvurusu", MentorshipRequestUrgency.THIS_WEEK,
				MentorshipRequestFormat.SINGLE_MEETING, MeetingMode.ONLINE, null, null, null));

		verify(notificationService).create(eq(mentor), eq(Texts.get(mentor, "notification.newRequest.title")),
				argThat((String body) -> body.contains(Texts.get(mentor, "peerTopic.CAREER_INTERNSHIP"))
						&& !body.contains("CAREER_INTERNSHIP")),
				eq("/mentor-dashboard"));
	}

	// The names and evidence kept with a request are the mentor's own, whatever the client put in the snapshot.
	@Test
	void create_keepsTheRecommendationSnapshotWithTheMentorsOwnProfileDetails() {
		stubCreationUpToTheSave();
		MentorEvidenceResponse confirmed = new MentorEvidenceResponse("sector", "Fintech'te 8 yıl",
				"8 yıl ödeme sistemleri", 2, "v3");
		AppUser otherMentor = user(OTHER_MENTOR_ID, "selin@mentor.com", "Selin Aksoy", UserRole.MENTOR);
		when(mentorProfileService.findAll()).thenReturn(List.of(
				mentorProfile(MENTOR_ID, "Dr. Kemal Arslan", confirmed),
				mentorProfile(OTHER_MENTOR_ID, "Selin Aksoy")));
		when(domainLookupService.requireUser(OTHER_MENTOR_ID)).thenReturn(otherMentor);
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(NEW_REQUEST_ID))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(NEW_REQUEST_ID)).thenReturn(Optional.empty());

		mentorshipRequestService.create(submissionWith("Need guidance", snapshot(
				recommended(MENTOR_ID, 1, true, new RecommendationEvidenceSubmission(" sector ",
						" Fintech'te 8 yıl", "8 yıl ödeme sistemleri ", 2, "v3")),
				recommended(OTHER_MENTOR_ID, 2, false))));

		ArgumentCaptor<MentorshipRequestRecommendationRun> saved = ArgumentCaptor
				.forClass(MentorshipRequestRecommendationRun.class);
		verify(recommendationRunRepository).saveAndFlush(saved.capture());
		MentorshipRequestRecommendationRun run = saved.getValue();
		assertThat(run.getRequest().getId()).isEqualTo(NEW_REQUEST_ID);
		assertThat(run.getMatchingMethod()).isEqualTo("hybrid");
		assertThat(run.getRecommendations()).hasSize(2);
		MentorshipRequestRecommendationItem chosen = run.getRecommendations().getFirst();
		assertThat(chosen.isSelected()).isTrue();
		assertThat(chosen.getMentor().getId()).isEqualTo(MENTOR_ID);
		assertThat(chosen.getMentorName()).isEqualTo("Dr. Kemal Arslan");
		assertThat(chosen.getProfessionalTitle()).isEqualTo("CTO");
		assertThat(chosen.getCompany()).isEqualTo("Acme");
		assertThat(chosen.getReasons()).containsExactly("Fintech deneyimi");
		assertThat(chosen.getEvidence()).singleElement().satisfies(evidence -> {
			assertThat(evidence.getClaim()).isEqualTo("Fintech'te 8 yıl");
			assertThat(evidence.getQuote()).isEqualTo("8 yıl ödeme sistemleri");
			assertThat(evidence.getSourcePage()).isEqualTo(2);
		});
		MentorshipRequestRecommendationItem alternative = run.getRecommendations().get(1);
		assertThat(alternative.isSelected()).isFalse();
		assertThat(alternative.getMentor()).isSameAs(otherMentor);
		assertThat(alternative.getEvidence()).isEmpty();
	}

	@Test
	void create_refusesASnapshotWhoseChosenMentorIsNotTheOneRequested() {
		stubCreationUpToTheSave();

		assertSnapshotIsRefused(
				snapshot(recommended(MENTOR_ID, 1, false), recommended(OTHER_MENTOR_ID, 2, true)),
				"select the request mentor exactly once");
	}

	@Test
	void create_refusesASnapshotThatMarksTwoMentorsAsChosen() {
		stubCreationUpToTheSave();

		assertSnapshotIsRefused(
				snapshot(recommended(MENTOR_ID, 1, true), recommended(OTHER_MENTOR_ID, 2, true)),
				"select the request mentor exactly once");
	}

	@Test
	void create_refusesASnapshotWithARepeatedRank() {
		stubCreationUpToTheSave();

		assertSnapshotIsRefused(
				snapshot(recommended(MENTOR_ID, 1, true), recommended(OTHER_MENTOR_ID, 1, false)),
				"ranks and mentors must be unique");
	}

	@Test
	void create_refusesASnapshotThatListsAMentorTwice() {
		stubCreationUpToTheSave();

		assertSnapshotIsRefused(
				snapshot(recommended(MENTOR_ID, 1, true), recommended(MENTOR_ID, 2, false)),
				"ranks and mentors must be unique");
	}

	@Test
	void create_refusesASnapshotNamingSomeoneWhoIsNotAListedMentor() {
		stubCreationUpToTheSave();
		when(mentorProfileService.findAll()).thenReturn(List.of(mentorProfile(MENTOR_ID, "Dr. Kemal Arslan")));

		assertSnapshotIsRefused(
				snapshot(recommended(MENTOR_ID, 1, true), recommended(OTHER_MENTOR_ID, 2, false)),
				"unknown mentor");
	}

	@Test
	void create_refusesEvidenceThatIsNotOnTheMentorsConfirmedProfile() {
		MentorEvidenceResponse confirmed = new MentorEvidenceResponse("sector", "Fintech'te 8 yıl",
				"8 yıl ödeme sistemleri", 2, "v3");
		List<RecommendationEvidenceSubmission> tampered = List.of(
				new RecommendationEvidenceSubmission("stage", "Fintech'te 8 yıl", "8 yıl ödeme sistemleri", 2, "v3"),
				new RecommendationEvidenceSubmission("sector", "Fintech'te 20 yıl", "8 yıl ödeme sistemleri", 2,
						"v3"),
				new RecommendationEvidenceSubmission("sector", "Fintech'te 8 yıl", "20 yıl ödeme sistemleri", 2,
						"v3"),
				new RecommendationEvidenceSubmission("sector", "Fintech'te 8 yıl", "8 yıl ödeme sistemleri", 5,
						"v3"),
				new RecommendationEvidenceSubmission("sector", "Fintech'te 8 yıl", "8 yıl ödeme sistemleri", null,
						"v3"),
				new RecommendationEvidenceSubmission("sector", "Fintech'te 8 yıl", "8 yıl ödeme sistemleri", 2,
						"v2"));
		for (RecommendationEvidenceSubmission evidence : tampered) {
			stubCreationUpToTheSave();
			when(mentorProfileService.findAll())
					.thenReturn(List.of(mentorProfile(MENTOR_ID, "Dr. Kemal Arslan", confirmed)));

			assertThatThrownBy(() -> mentorshipRequestService.create(
					submissionWith("Need guidance", snapshot(recommended(MENTOR_ID, 1, true, evidence)))))
					.as("evidence %s", evidence)
					.isInstanceOf(InvalidRequestException.class)
					.hasMessageContaining("mentor's confirmed profile");
		}
		verify(recommendationRunRepository, never()).saveAndFlush(any());
		verifyNoInteractions(notificationService, mailService);
	}

	// --- Deciding: who may answer, which answers exist, and what each one sets off ---

	private MentorshipRequest stubRequestForItsMentor(MentorshipRequestStatus status) {
		MentorshipRequest request = requestIn(status);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(domainLookupService.requireUser(MENTOR_ID)).thenReturn(request.getMentor());
		return request;
	}

	private static DecideMentorshipRequest decision(MentorshipRequestStatus status, String message) {
		return new DecideMentorshipRequest(MENTOR_ID, status, message, null);
	}

	@Test
	void decide_refusesAMentorTheRequestWasNotSentTo() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.PENDING);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(domainLookupService.requireUser(OTHER_MENTOR_ID))
				.thenReturn(user(OTHER_MENTOR_ID, "selin@mentor.com", "Selin Aksoy", UserRole.MENTOR));

		assertThatThrownBy(() -> mentorshipRequestService.decide(REQUEST_ID, new DecideMentorshipRequest(
				OTHER_MENTOR_ID, MentorshipRequestStatus.ACCEPTED, "Olur", null)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("Only the assigned mentor");
		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.PENDING);
		verify(mentorshipRequestRepository, never()).saveAndFlush(any());
	}

	@Test
	void decide_refusesTheAssignedPersonOnceTheyNoLongerHoldTheMentorRole() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.PENDING);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(domainLookupService.requireUser(MENTOR_ID))
				.thenReturn(user(MENTOR_ID, "kemal@mentor.com", "Dr. Kemal Arslan", UserRole.MENTEE));

		assertThatThrownBy(() -> mentorshipRequestService.decide(REQUEST_ID,
				decision(MentorshipRequestStatus.ACCEPTED, "Olur")))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("Only the assigned mentor");
		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.PENDING);
	}

	@Test
	void decide_refusesARequestThatIsNoLongerWaitingForTheMentor() {
		for (MentorshipRequestStatus status : List.of(MentorshipRequestStatus.ACCEPTED,
				MentorshipRequestStatus.DECLINED, MentorshipRequestStatus.WITHDRAWN,
				MentorshipRequestStatus.COUNTER_PROPOSED)) {
			MentorshipRequest request = stubRequestForItsMentor(status);

			assertThatThrownBy(() -> mentorshipRequestService.decide(REQUEST_ID,
					decision(MentorshipRequestStatus.DECLINED, "Vazgeçtim")))
					.isInstanceOf(InvalidRequestException.class)
					.hasMessageContaining("Only pending requests");
			assertThat(request.getStatus()).isEqualTo(status);
			assertThat(request.getRejectionReason()).isNull();
		}
		verify(mentorshipRequestRepository, never()).saveAndFlush(any());
	}

	@Test
	void decide_refusesAnAnswerThatIsNotOneOfTheFourDecisions() {
		for (MentorshipRequestStatus notADecision : List.of(MentorshipRequestStatus.PENDING,
				MentorshipRequestStatus.WITHDRAWN)) {
			MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);

			assertThatThrownBy(() -> mentorshipRequestService.decide(REQUEST_ID, decision(notADecision, "Hmm")))
					.isInstanceOf(InvalidRequestException.class)
					.hasMessageContaining("Decision status must be");
			assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.PENDING);
		}
		verify(mentorshipRequestRepository, never()).saveAndFlush(any());
	}

	@Test
	void decide_refusesACounterProposalThatNamesNoTime() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);

		assertThatThrownBy(() -> mentorshipRequestService.decide(REQUEST_ID,
				decision(MentorshipRequestStatus.COUNTER_PROPOSED, "Başka bir gün olsun.\nproposedSlots:yarın")))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("At least one proposed slot");
		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.PENDING);
		verify(mentorshipRequestMessageRepository, never()).saveAndFlush(any());
	}

	@Test
	void decide_canAnswerARequestThatWasWaitingForMoreInformation() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.MORE_INFO_REQUESTED);
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		stubResponseLookups();

		var result = mentorshipRequestService.decide(REQUEST_ID,
				decision(MentorshipRequestStatus.ACCEPTED, "Teşekkürler, başlayalım"));

		assertThat(result.status()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
	}

	@Test
	void decide_decliningKeepsTheReasonAndStartsNothing() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		stubResponseLookups();

		var result = mentorshipRequestService.decide(REQUEST_ID, new DecideMentorshipRequest(MENTOR_ID,
				MentorshipRequestStatus.DECLINED, "  Uzmanlık alanım değil  ", List.of("Pitch deck")));

		assertThat(result.status()).isEqualTo(MentorshipRequestStatus.DECLINED);
		assertThat(result.rejectionReason()).isEqualTo("Uzmanlık alanım değil");
		assertThat(result.mentorMessage()).isNull();
		verifyNoInteractions(documentRequestService);
		verify(meetingRepository, never()).saveAndFlush(any());
		verify(mentorshipRequestMessageRepository, never()).saveAndFlush(any());
		verify(notificationService).create(request.getRequester(),
				Texts.get(request.getRequester(), "notification.requestDeclined.title"), "Uzmanlık alanım değil",
				"/mentor-request/status?request=" + REQUEST_ID);
	}

	@Test
	void decide_askingForMoreInformationPostsTheQuestionAndTellsTheMentee() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		stubResponseLookups();

		mentorshipRequestService.decide(REQUEST_ID,
				decision(MentorshipRequestStatus.MORE_INFO_REQUESTED, "Gelir modeliniz nedir?"));

		verify(mentorshipRequestMessageRepository).saveAndFlush(
				argThat((MentorshipRequestMessage question) -> question
						.getMessageType() == MentorshipRequestMessageType.MENTOR_QUESTION
						&& question.getBody().equals("Gelir modeliniz nedir?")
						&& question.getAuthor().getId().equals(MENTOR_ID)));
		assertThat(request.getMentorReadAt()).isNotNull();
		verify(meetingRepository, never()).saveAndFlush(any());
		verify(notificationService).create(request.getRequester(),
				Texts.get(request.getRequester(), "notification.requestInfoNeeded.title"),
				"Gelir modeliniz nedir?", "/mentor-request/status?request=" + REQUEST_ID);
	}

	@Test
	void decide_counterProposingTellsTheMenteeThereAreNewTimes() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		stubResponseLookups();
		String message = "Alternatif öneriyorum.\nproposedSlots:2099-09-12T15:00";

		mentorshipRequestService.decide(REQUEST_ID, decision(MentorshipRequestStatus.COUNTER_PROPOSED, message));

		verify(meetingRepository, never()).saveAndFlush(any());
		verify(notificationService).create(request.getRequester(),
				Texts.get(request.getRequester(), "notification.requestCounterProposed.title"), message,
				"/mentor-request/status?request=" + REQUEST_ID);
	}

	@Test
	void decide_acceptingWithATimeBooksThatMeetingAndCarriesTheDocumentRequestsOver() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		request.setRequesterMessage("preferredSlots:2099-01-05T10:00");
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(meetingRepository.saveAndFlush(any(Meeting.class))).thenAnswer(call -> call.getArgument(0));
		stubResponseLookups();

		mentorshipRequestService.decide(REQUEST_ID, new DecideMentorshipRequest(MENTOR_ID,
				MentorshipRequestStatus.ACCEPTED, "Görüşme saati: 2099-03-04T11:00", List.of("Pitch deck")));

		ArgumentCaptor<Meeting> booked = ArgumentCaptor.forClass(Meeting.class);
		verify(meetingRepository).saveAndFlush(booked.capture());
		assertThat(booked.getValue().getScheduledAt())
				.isEqualTo(MeetingSlotTimes.parseMachineSlot("2099-03-04T11:00"));
		assertThat(booked.getValue().getDurationMinutes()).isEqualTo(45);
		assertThat(booked.getValue().getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		assertThat(booked.getValue().getAgenda()).isEqualTo("Product strategy — Mentorluk Görüşmesi");
		assertThat(booked.getValue().getMentorshipRequest()).isSameAs(request);
		verify(documentRequestService).saveTitlesOnRequest(request, request.getMentor(), List.of("Pitch deck"));
		verify(documentRequestService).copyFromRequestToMeeting(request, booked.getValue());
		verify(notificationService).create(request.getRequester(),
				Texts.get(request.getRequester(), "notification.requestAccepted.title"),
				"Görüşme saati: 2099-03-04T11:00", "/mentor-request/status?request=" + REQUEST_ID);
	}

	@Test
	void decide_acceptingAPeerRequestNamesItsCategoryInTheAgenda() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		request.setSupportArea("CAREER_INTERNSHIP");
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(meetingRepository.saveAndFlush(any(Meeting.class))).thenAnswer(call -> call.getArgument(0));
		stubResponseLookups();

		mentorshipRequestService.decide(REQUEST_ID, new DecideMentorshipRequest(MENTOR_ID,
				MentorshipRequestStatus.ACCEPTED, "Görüşme saati: 2099-03-04T11:00", List.of()));

		ArgumentCaptor<Meeting> booked = ArgumentCaptor.forClass(Meeting.class);
		verify(meetingRepository).saveAndFlush(booked.capture());
		assertThat(booked.getValue().getAgenda()).isEqualTo("Kariyer ve Staj — Mentorluk Görüşmesi");
	}

	@Test
	void decide_acceptingARequestThatAlreadyHasAMeetingKeepsThatMeeting() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		Meeting existing = Meeting.forMentorshipRequest(request, slot("00000000-0000-0000-0000-000000000911",
				request.getMentor(), Instant.parse("2099-02-01T09:00:00Z")));
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(REQUEST_ID))
				.thenReturn(List.of());
		when(recommendationRunRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.empty());
		when(meetingRepository.findNotCancelledByMentorshipRequestId(REQUEST_ID)).thenReturn(List.of(existing));

		mentorshipRequestService.decide(REQUEST_ID,
				decision(MentorshipRequestStatus.ACCEPTED, "Görüşme saati: 2099-03-04T11:00"));

		verify(meetingRepository, never()).saveAndFlush(any());
		assertThat(existing.getScheduledAt()).isEqualTo(Instant.parse("2099-02-01T09:00:00Z"));
		verify(documentRequestService).copyFromRequestToMeeting(request, existing);
	}

	@Test
	void decide_acceptingWithNoTimeFromEitherSideLeavesTheMeetingForLater() {
		MentorshipRequest request = stubRequestForItsMentor(MentorshipRequestStatus.PENDING);
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		stubResponseLookups();

		mentorshipRequestService.decide(REQUEST_ID, decision(MentorshipRequestStatus.ACCEPTED, "Olur, görüşelim"));

		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		verify(meetingRepository, never()).saveAndFlush(any());
		verify(documentRequestService, never()).copyFromRequestToMeeting(any(), any());
	}

	// --- Taking a proposed time, and messages from the startup ---

	@Test
	void acceptProposedSlot_booksTheChosenTimeAndTellsTheMentor() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.COUNTER_PROPOSED);
		request.setMentorMessage("Alternatif.\nproposedSlots:2099-09-12T15:00,2099-09-13T10:30");
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(meetingRepository.saveAndFlush(any(Meeting.class))).thenAnswer(call -> call.getArgument(0));
		stubResponseLookups();

		mentorshipRequestService.acceptProposedSlot(REQUEST_ID,
				new AcceptProposedSlotRequest(REQUESTER_ID, " 2099-09-13T10:30 "));

		verify(meetingRepository).saveAndFlush(argThat((Meeting meeting) -> MeetingSlotTimes
				.parseMachineSlot("2099-09-13T10:30").equals(meeting.getScheduledAt())
				&& meeting.getStatus() == MeetingStatus.SCHEDULED));
		verify(notificationService).create(request.getMentor(), NotificationCategory.MEETING_CHANGE,
				Texts.get(request.getMentor(), "notification.slotChosen.title"),
				Texts.get(request.getMentor(), "notification.slotChosen.body", "Ayşe Demir"), "/mentorships");
	}

	@Test
	void acceptProposedSlot_refusesATimeAnotherRequestHoldsOrBooked() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.COUNTER_PROPOSED);
		request.setMentorMessage("Alternatif.\nproposedSlots:2099-09-12T15:00");
		Instant startsAt = MeetingSlotTimes.parseMachineSlot("2099-09-12T15:00");
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		when(mentorSlotHolds.isTaken(MENTOR_ID, startsAt)).thenReturn(true);

		assertThatThrownBy(() -> mentorshipRequestService.acceptProposedSlot(REQUEST_ID,
				new AcceptProposedSlotRequest(REQUESTER_ID, "2099-09-12T15:00")))
				.isInstanceOf(ConflictException.class);

		InOrder order = inOrder(mentorSlotHolds, mentorshipRequestRepository);
		order.verify(mentorSlotHolds).lock(MENTOR_ID);
		order.verify(mentorshipRequestRepository).saveAndFlush(request);
		order.verify(mentorSlotHolds).isTaken(MENTOR_ID, startsAt);
		verify(meetingRepository, never()).saveAndFlush(any());
		verify(notificationService, never()).create(any(), any(NotificationCategory.class), any(), any(), any());
	}

	@Test
	void acceptProposedSlot_refusesAnyoneButTheRequester() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.COUNTER_PROPOSED);
		request.setMentorMessage("proposedSlots:2099-09-12T15:00");
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));

		assertThatThrownBy(() -> mentorshipRequestService.acceptProposedSlot(REQUEST_ID,
				new AcceptProposedSlotRequest(MENTOR_ID, "2099-09-12T15:00")))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("Only the requester");
		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.COUNTER_PROPOSED);
	}

	@Test
	void acceptProposedSlot_refusesARequestTheMentorHasNotCounterProposedOn() {
		for (MentorshipRequestStatus status : List.of(MentorshipRequestStatus.PENDING,
				MentorshipRequestStatus.ACCEPTED, MentorshipRequestStatus.DECLINED)) {
			MentorshipRequest request = requestIn(status);
			request.setMentorMessage("proposedSlots:2099-09-12T15:00");
			when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));

			assertThatThrownBy(() -> mentorshipRequestService.acceptProposedSlot(REQUEST_ID,
					new AcceptProposedSlotRequest(REQUESTER_ID, "2099-09-12T15:00")))
					.isInstanceOf(InvalidRequestException.class)
					.hasMessageContaining("Only counter-proposed requests");
			assertThat(request.getStatus()).isEqualTo(status);
		}
		verifyNoInteractions(meetingRepository);
	}

	@Test
	void acceptProposedSlot_refusesATimeTheMentorDidNotPropose() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.COUNTER_PROPOSED);
		request.setMentorMessage("proposedSlots:2099-09-12T15:00,2099-09-13T10:30");
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));

		for (String notProposed : List.of("2099-09-14T09:00", "12 Eylül 15:00")) {
			assertThatThrownBy(() -> mentorshipRequestService.acceptProposedSlot(REQUEST_ID,
					new AcceptProposedSlotRequest(REQUESTER_ID, notProposed)))
					.isInstanceOf(InvalidRequestException.class)
					.hasMessageContaining("not among the mentor proposals");
		}
		assertThat(request.getStatus()).isEqualTo(MentorshipRequestStatus.COUNTER_PROPOSED);
		verifyNoInteractions(meetingRepository, notificationService);
	}

	@Test
	void reply_refusesAnyoneButTheRequester() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.PENDING);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));

		assertThatThrownBy(() -> mentorshipRequestService.reply(REQUEST_ID,
				new ReplyToMentorshipRequest(MENTOR_ID, "Merhaba")))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("Only the requester");
		verify(mentorshipRequestMessageRepository, never()).saveAndFlush(any());
	}

	@Test
	void reply_refusesARequestThatIsClosed() {
		for (MentorshipRequestStatus closed : List.of(MentorshipRequestStatus.DECLINED,
				MentorshipRequestStatus.WITHDRAWN)) {
			when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(requestIn(closed)));

			assertThatThrownBy(() -> mentorshipRequestService.reply(REQUEST_ID,
					new ReplyToMentorshipRequest(REQUESTER_ID, "Merhaba")))
					.isInstanceOf(InvalidRequestException.class)
					.hasMessageContaining("open mentorship request");
		}
		verify(mentorshipRequestMessageRepository, never()).saveAndFlush(any());
		verifyNoInteractions(notificationService);
	}

	@Test
	void reply_toACounterProposalIsAnOrdinaryMessageAndLeavesTheProposalOpen() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.COUNTER_PROPOSED);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(mentorshipRequestRepository.saveAndFlush(request)).thenReturn(request);
		stubResponseLookups();

		var result = mentorshipRequestService.reply(REQUEST_ID,
				new ReplyToMentorshipRequest(REQUESTER_ID, "Cuma olabilir mi?"));

		assertThat(result.status()).isEqualTo(MentorshipRequestStatus.COUNTER_PROPOSED);
		assertThat(result.menteeReadAt()).isNotNull();
		verify(mentorshipRequestMessageRepository).saveAndFlush(
				argThat((MentorshipRequestMessage message) -> message
						.getMessageType() == MentorshipRequestMessageType.MENTEE_MESSAGE));
	}

	@Test
	void markRead_rejectsSomeoneWithNoStartupWhoIsNotTheMentor() {
		MentorshipRequest request = requestIn(MentorshipRequestStatus.ACCEPTED);
		AppUser stranger = user(OTHER_MENTOR_ID, "selin@mentor.com", "Selin Aksoy", UserRole.MENTOR);
		when(mentorshipRequestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
		when(domainLookupService.requireUser(OTHER_MENTOR_ID)).thenReturn(stranger);

		assertThatThrownBy(() -> mentorshipRequestService.markRead(REQUEST_ID, OTHER_MENTOR_ID))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("not part of this conversation");
		assertThat(request.getMentorReadAt()).isNull();
		assertThat(request.getMenteeReadAt()).isNull();
	}

	@Test
	void aSignedInCallerListsAndReadsOnlyRequestsTheyTakePartIn() {
		UUID caller = UUID.randomUUID();
		AppUser outsider = new AppUser();
		outsider.setId(caller);
		outsider.setRole(UserRole.MENTOR);
		UUID foreignStartup = UUID.randomUUID();
		when(domainLookupService.requireUser(caller)).thenReturn(outsider);
		when(startupAccessService.isTeamOrStaff(outsider, foreignStartup)).thenReturn(false);
		Organization startup = new Organization();
		startup.setId(foreignStartup);
		AppUser mentor = new AppUser();
		mentor.setId(UUID.randomUUID());
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setMentor(mentor);
		request.setOrganization(startup);
		when(mentorshipRequestRepository.findById(request.getId())).thenReturn(Optional.of(request));

		assertThatThrownBy(() -> mentorshipRequestService.findAll(caller, null, mentor.getId(), null))
				.isInstanceOf(ResponseStatusException.class);
		assertThatThrownBy(() -> mentorshipRequestService.findAll(caller, null, null, foreignStartup))
				.isInstanceOf(ResponseStatusException.class);
		assertThatThrownBy(() -> mentorshipRequestService.findAll(caller, mentor.getId(), null, null))
				.isInstanceOf(ResponseStatusException.class);
		assertThatThrownBy(() -> mentorshipRequestService.findById(request.getId(), caller))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> mentorshipRequestService.findAvailability(request.getId(), caller))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> mentorshipRequestService.findAlternatives(request.getId(), caller))
				.isInstanceOf(ResourceNotFoundException.class);
	}

	@Test
	void aRequestGoesOutOnlyForTheRequestersOwnStartup() {
		AppUser requester = new AppUser();
		requester.setId(UUID.randomUUID());
		Organization own = new Organization();
		own.setId(UUID.randomUUID());
		requester.setOrganization(own);
		when(domainLookupService.requireUser(requester.getId())).thenReturn(requester);

		assertThatThrownBy(() -> mentorshipRequestService.submit(requester.getId(),
				new CreateMentorshipRequestSubmission(
						requester.getId(), UUID.randomUUID(), UUID.randomUUID(), "Ekip", "Satış", "Özet",
						MentorshipRequestUrgency.NOT_URGENT, MentorshipRequestFormat.SINGLE_MEETING, MeetingMode.ONLINE,
						null,
						null, null)))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

		verify(mentorshipRequestRepository, never()).saveAndFlush(any());
	}

	@Test
	void aCallersOwnRequestMayNotPassForAPeerRequest() {
		AppUser requester = new AppUser();
		requester.setId(UUID.randomUUID());
		Organization own = new Organization();
		own.setId(UUID.randomUUID());
		requester.setOrganization(own);
		when(domainLookupService.requireUser(requester.getId())).thenReturn(requester);

		// A peer topic code marks the request whose one picked time holds the mentor's slot.
		assertThatThrownBy(() -> mentorshipRequestService.submit(requester.getId(),
				new CreateMentorshipRequestSubmission(
						requester.getId(), null, UUID.randomUUID(), "Ekip", " CAREER_INTERNSHIP ", "Özet",
						MentorshipRequestUrgency.NOT_URGENT, MentorshipRequestFormat.SINGLE_MEETING, MeetingMode.ONLINE,
						"preferredSlots:2099-03-04T17:00, 2099-03-04T17:30",
						null, null)))
				.isInstanceOf(InvalidRequestException.class);

		verify(mentorshipRequestRepository, never()).saveAndFlush(any());
	}

	@Test
	void anUnscopedListIsTheSignedInCallersOwnTeams() {
		Organization team = new Organization();
		team.setId(UUID.randomUUID());
		AppUser member = new AppUser();
		member.setId(UUID.randomUUID());
		member.setOrganization(team);
		AppUser teamless = new AppUser();
		teamless.setId(UUID.randomUUID());
		when(domainLookupService.requireUser(member.getId())).thenReturn(member);
		when(domainLookupService.requireUser(teamless.getId())).thenReturn(teamless);
		when(startupAccessService.isTeamOrStaff(member, team.getId())).thenReturn(true);

		assertThat(mentorshipRequestService.findAll(member.getId(), null, null, null)).isEmpty();
		assertThat(mentorshipRequestService.findAll(teamless.getId(), null, null, null)).isEmpty();

		verify(mentorshipRequestRepository).findByOrganizationIdOrderByCreatedAtDesc(team.getId());
	}
}
