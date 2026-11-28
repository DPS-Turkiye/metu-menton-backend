package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.ActionItemStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.dto.requests.CreateActionItemRequest;
import com.dps.teknokent.dto.requests.UpdateActionItemRequest;
import com.dps.teknokent.dto.responses.ActionItemResponse;
import com.dps.teknokent.entity.ActionItem;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.ActionItemRepository;

@ExtendWith(MockitoExtension.class)
class ActionItemServiceTest {

	@Mock
	private ActionItemRepository actionItemRepository;

	@Mock
	private DomainLookupService domainLookupService;

	@Mock
	private NotificationService notificationService;

	@Mock
	private StartupAccessService startupAccessService;

	@InjectMocks
	private ActionItemService actionItemService;

	@Test
	void findByOrganization_returnsMappedResponsesInReverseChronologicalOrder() {
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		Organization organization = organization(organizationId, "Teknokent");
		AppUser owner = user(UUID.fromString("00000000-0000-0000-0000-000000000201"), "Ayşe Yılmaz");
		ActionItem actionItem = new ActionItem();
		actionItem.setId(UUID.fromString("00000000-0000-0000-0000-000000000301"));
		actionItem.setOrganization(organization);
		actionItem.setOwner(owner);
		actionItem.setTitle("Onboarding checklist");
		actionItem.setDescription("Document all setup steps");
		actionItem.setStatus(ActionItemStatus.OPEN);
		actionItem.setDueDate(LocalDate.of(2026, 9, 15));
		actionItem.setCompletionNotes(null);
		actionItem.setCreatedAt(Instant.parse("2026-08-20T10:00:00Z"));
		actionItem.setUpdatedAt(Instant.parse("2026-08-20T10:05:00Z"));

		when(actionItemRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId))
				.thenReturn(List.of(actionItem));

		var result = actionItemService.findByOrganization(organizationId, UUID.randomUUID());

		assertThat(result).hasSize(1);
		assertThat(result.getFirst().id()).isEqualTo(actionItem.getId());
		assertThat(result.getFirst().organizationId()).isEqualTo(organization.getId());
		assertThat(result.getFirst().title()).isEqualTo("Onboarding checklist");
		assertThat(result.getFirst().status()).isEqualTo(ActionItemStatus.OPEN);
	}

	@Test
	void create_createsActionItemWithOpenStatus() {
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		UUID meetingId = UUID.fromString("00000000-0000-0000-0000-000000000110");
		UUID ownerId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		Organization organization = organization(organizationId, "Teknokent");
		Meeting meeting = new Meeting();
		meeting.setId(meetingId);
		meeting.setOrganization(organization);
		AppUser owner = user(ownerId, "Ayşe Yılmaz");

		CreateActionItemRequest request = new CreateActionItemRequest(
				organizationId,
				null,
				meetingId,
				ownerId,
				"Prepare onboarding checklist",
				"Review onboarding docs and assign owners",
				LocalDate.of(2026, 9, 15));

		when(domainLookupService.requireOrganization(organizationId)).thenReturn(organization);
		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting);
		when(domainLookupService.requireUser(ownerId)).thenReturn(owner);
		when(actionItemRepository.saveAndFlush(any(ActionItem.class))).thenAnswer(invocation -> {
			ActionItem saved = invocation.getArgument(0);
			saved.setId(UUID.fromString("00000000-0000-0000-0000-000000000301"));
			saved.setCreatedAt(Instant.parse("2026-08-20T10:00:00Z"));
			saved.setUpdatedAt(Instant.parse("2026-08-20T10:05:00Z"));
			return saved;
		});

		var result = actionItemService.create(teamMemberOf(organization), request);

		assertThat(result.id()).isEqualTo(UUID.fromString("00000000-0000-0000-0000-000000000301"));
		assertThat(result.organizationName()).isEqualTo("Teknokent");
		assertThat(result.ownerId()).isEqualTo(ownerId);
		assertThat(result.title()).isEqualTo("Prepare onboarding checklist");
		assertThat(result.status()).isEqualTo(ActionItemStatus.OPEN);
	}

	@Test
	void create_throwsWhenMeetingBelongsToAnotherOrganization() {
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		UUID otherOrganizationId = UUID.fromString("00000000-0000-0000-0000-000000000999");
		UUID meetingId = UUID.fromString("00000000-0000-0000-0000-000000000110");
		UUID ownerId = UUID.fromString("00000000-0000-0000-0000-000000000201");

		Organization organization = organization(organizationId, "Teknokent");
		Organization otherOrganization = organization(otherOrganizationId, "Another Org");
		Meeting meeting = new Meeting();
		meeting.setId(meetingId);
		meeting.setOrganization(otherOrganization);

		CreateActionItemRequest request = new CreateActionItemRequest(
				organizationId,
				null,
				meetingId,
				ownerId,
				"Prepare onboarding checklist",
				"Review onboarding docs and assign owners",
				LocalDate.of(2026, 9, 15));

		when(domainLookupService.requireOrganization(organizationId)).thenReturn(organization);
		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting);

		UUID caller = teamMemberOf(organization);
		assertThatThrownBy(() -> actionItemService.create(caller, request))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("same organization");
	}

	@Test
	void update_updatesExistingActionItem() {
		UUID actionItemId = UUID.fromString("00000000-0000-0000-0000-000000000301");
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		UUID ownerId = UUID.fromString("00000000-0000-0000-0000-000000000201");

		Organization organization = organization(organizationId, "Teknokent");
		AppUser oldOwner = user(UUID.fromString("00000000-0000-0000-0000-000000000202"), "Esra Demir");
		AppUser newOwner = user(ownerId, "Ayşe Yılmaz");

		ActionItem actionItem = new ActionItem();
		actionItem.setId(actionItemId);
		actionItem.setOrganization(organization);
		actionItem.setOwner(oldOwner);
		actionItem.setTitle("Prepare onboarding checklist");
		actionItem.setDescription("Old description");
		actionItem.setStatus(ActionItemStatus.OPEN);
		actionItem.setDueDate(LocalDate.of(2026, 9, 15));
		actionItem.setCompletionNotes(null);
		actionItem.setCreatedAt(Instant.parse("2026-08-20T10:00:00Z"));
		actionItem.setUpdatedAt(Instant.parse("2026-08-20T10:05:00Z"));

		UpdateActionItemRequest request = new UpdateActionItemRequest(
				ownerId,
				"Finalize onboarding",
				"All handoff docs completed",
				ActionItemStatus.COMPLETED,
				LocalDate.of(2026, 9, 20),
				"Completed after stakeholder review");

		when(actionItemRepository.findByIdAndOrganizationId(actionItemId, organizationId))
				.thenReturn(Optional.of(actionItem));
		when(domainLookupService.requireUser(ownerId)).thenReturn(newOwner);
		when(actionItemRepository.saveAndFlush(actionItem)).thenReturn(actionItem);

		var result = actionItemService.update(actionItemId, organizationId, null, onTeam(organization), request);

		assertThat(result.title()).isEqualTo("Finalize onboarding");
		assertThat(result.status()).isEqualTo(ActionItemStatus.COMPLETED);
		assertThat(result.ownerId()).isEqualTo(ownerId);
		assertThat(result.completionNotes()).isEqualTo("Completed after stakeholder review");
	}

	@Test
	void findByOrganization_neverReturnsAnotherOrganizationsActionItems() {
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000101");

		when(actionItemRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId))
				.thenReturn(List.of());

		assertThat(actionItemService.findByOrganization(organizationId, UUID.randomUUID())).isEmpty();
	}

	@Test
	void update_throwsWhenActionItemBelongsToAnotherOrganization() {
		UUID actionItemId = UUID.fromString("00000000-0000-0000-0000-000000000301");
		UUID otherOrganizationId = UUID.fromString("00000000-0000-0000-0000-000000000999");

		UpdateActionItemRequest request = new UpdateActionItemRequest(
				null, "Hijacked title", null, ActionItemStatus.COMPLETED, null, null);

		when(actionItemRepository.findByIdAndOrganizationId(actionItemId, otherOrganizationId))
				.thenReturn(Optional.empty());

		UUID caller = onTeam(organization(otherOrganizationId, "Another Org"));
		assertThatThrownBy(() -> actionItemService.update(actionItemId, otherOrganizationId, null, caller, request))
				.isInstanceOf(ResourceNotFoundException.class)
				.hasMessageContaining("Action item not found");
	}

	@Test
	void update_tellsTheMentorWhenTheStartupCompletesTheirTask() {
		UUID actionItemId = UUID.fromString("00000000-0000-0000-0000-000000000301");
		UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000101"), "Atlas AI");
		AppUser mentor = user(UUID.fromString("00000000-0000-0000-0000-000000000501"), "Nihan Öztürk");
		MentorshipRequest mentorshipRequest = new MentorshipRequest();
		mentorshipRequest.setId(requestId);
		mentorshipRequest.setOrganization(organization);
		mentorshipRequest.setMentor(mentor);
		ActionItem actionItem = openItem(actionItemId, organization);
		actionItem.setMentorshipRequest(mentorshipRequest);
		when(actionItemRepository.findByIdAndOrganizationId(actionItemId, organization.getId()))
				.thenReturn(Optional.of(actionItem));
		when(actionItemRepository.saveAndFlush(actionItem)).thenReturn(actionItem);

		actionItemService.update(actionItemId, organization.getId(), null, onTeam(organization), completion());

		verify(notificationService).create(
				eq(mentor),
				eq(NotificationCategory.STARTUP_ACTIVITY),
				eq("Görev tamamlandı"),
				eq("Atlas AI «Rakip analizi» görevini tamamladı."),
				eq("/mentor-dashboard"));
	}

	@Test
	void update_doesNotRepeatTheNoticeForAnAlreadyCompletedTask() {
		UUID actionItemId = UUID.fromString("00000000-0000-0000-0000-000000000301");
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000101"), "Atlas AI");
		ActionItem actionItem = openItem(actionItemId, organization);
		actionItem.setStatus(ActionItemStatus.COMPLETED);
		when(actionItemRepository.findByIdAndOrganizationId(actionItemId, organization.getId()))
				.thenReturn(Optional.of(actionItem));
		when(actionItemRepository.saveAndFlush(actionItem)).thenReturn(actionItem);

		actionItemService.update(actionItemId, organization.getId(), null, onTeam(organization), completion());

		verify(notificationService, never()).create(any(), any(), any(), any(), any());
	}

	private static ActionItem openItem(UUID id, Organization organization) {
		ActionItem item = new ActionItem();
		item.setId(id);
		item.setOrganization(organization);
		item.setOwner(user(UUID.fromString("00000000-0000-0000-0000-000000000201"), "Gamze Kozak"));
		item.setTitle("Rakip analizi");
		item.setStatus(ActionItemStatus.OPEN);
		return item;
	}

	private static UpdateActionItemRequest completion() {
		return new UpdateActionItemRequest(null, null, null, ActionItemStatus.COMPLETED, null, null);
	}

	@Test
	void resolveOrganizationId_derivesOrganizationFromMentorshipRequest() {
		UUID mentorshipRequestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000101");

		MentorshipRequest mentorshipRequest = new MentorshipRequest();
		mentorshipRequest.setId(mentorshipRequestId);
		mentorshipRequest.setOrganization(organization(organizationId, "GreenLoop"));

		when(domainLookupService.requireMentorshipRequest(mentorshipRequestId)).thenReturn(mentorshipRequest);

		assertThat(actionItemService.resolveOrganizationId(null, mentorshipRequestId)).isEqualTo(organizationId);
	}

	@Test
	void create_linksTheTaskToTheRequestItWasSetThrough() {
		UUID mentorshipRequestId = UUID.fromString("00000000-0000-0000-0000-000000000401");
		UUID ownerId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000101"), "GreenLoop");
		MentorshipRequest mentorshipRequest = new MentorshipRequest();
		mentorshipRequest.setId(mentorshipRequestId);
		mentorshipRequest.setOrganization(organization);
		mentorshipRequest.setMentor(user(UUID.randomUUID(), "Mentor"));

		when(domainLookupService.requireMentorshipRequest(mentorshipRequestId)).thenReturn(mentorshipRequest);
		when(domainLookupService.requireOrganization(organization.getId())).thenReturn(organization);
		when(domainLookupService.requireUser(ownerId)).thenReturn(user(ownerId, "Ayşe Yılmaz"));
		when(actionItemRepository.saveAndFlush(any(ActionItem.class)))
				.thenAnswer(invocation -> invocation.getArgument(0));

		actionItemService.create(teamMemberOf(organization), new CreateActionItemRequest(
				null, mentorshipRequestId, null, ownerId, "Rakip analizi", null, null));

		ArgumentCaptor<ActionItem> saved = ArgumentCaptor.forClass(ActionItem.class);
		verify(actionItemRepository).saveAndFlush(saved.capture());
		assertThat(saved.getValue().getMentorshipRequest()).isSameAs(mentorshipRequest);
	}

	@Test
	void resolveOrganizationId_throwsWhenNeitherScopeIsGiven() {
		assertThatThrownBy(() -> actionItemService.resolveOrganizationId(null, null))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("exactly one");
	}

	@Test
	void resolveOrganizationId_throwsWhenBothScopesAreGiven() {
		assertThatThrownBy(() -> actionItemService.resolveOrganizationId(
				UUID.fromString("00000000-0000-0000-0000-000000000101"),
				UUID.fromString("00000000-0000-0000-0000-000000000401")))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("exactly one");
	}

	@Test
	void findByRequests_listsEveryRequestsItemsInOneQueryAndSaysWhichRequestEachIsFor() {
		Organization organization = organization(UUID.fromString("00000000-0000-0000-0000-000000000101"), "GreenLoop");
		MentorshipRequest first = new MentorshipRequest();
		first.setId(UUID.fromString("00000000-0000-0000-0000-000000000401"));
		MentorshipRequest second = new MentorshipRequest();
		second.setId(UUID.fromString("00000000-0000-0000-0000-000000000402"));
		ActionItem firstTask = openItem(UUID.fromString("00000000-0000-0000-0000-000000000301"), organization);
		firstTask.setMentorshipRequest(first);
		ActionItem secondTask = openItem(UUID.fromString("00000000-0000-0000-0000-000000000302"), organization);
		secondTask.setMentorshipRequest(second);
		List<UUID> ids = List.of(first.getId(), second.getId());
		when(actionItemRepository.findByMentorshipRequestIdInAndMentorshipRequestOrganizationIdOrderByCreatedAtDesc(
				ids, organization.getId()))
				.thenReturn(List.of(firstTask, secondTask));

		assertThat(actionItemService.findByRequests(ids, organization.getId(), null, UUID.randomUUID()))
				.extracting(ActionItemResponse::mentorshipRequestId)
				.containsExactly(first.getId(), second.getId());
	}

	@Test
	void findByRequests_asksForTheMentorsOwnRequestsWhenAMentorCalls() {
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000501");
		List<UUID> ids = List.of(UUID.fromString("00000000-0000-0000-0000-000000000401"));
		when(actionItemRepository.findByMentorshipRequestIdInAndMentorshipRequestMentorIdOrderByCreatedAtDesc(
				ids, mentorId))
				.thenReturn(List.of());

		assertThat(actionItemService.findByRequests(ids, null, mentorId, mentorId)).isEmpty();
	}

	@Test
	void findByRequests_takesOnlyOneScope() {
		List<UUID> ids = List.of(UUID.fromString("00000000-0000-0000-0000-000000000401"));

		assertThatThrownBy(() -> actionItemService.findByRequests(ids, UUID.randomUUID(), UUID.randomUUID(),
				UUID.randomUUID()))
				.isInstanceOf(InvalidRequestException.class);
	}

	@Test
	void findByRequests_skipsTheQueryForNoRequestsAndRejectsTooMany() {
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		assertThat(actionItemService.findByRequests(List.of(), organizationId, null, UUID.randomUUID())).isEmpty();
		List<UUID> tooMany = java.util.stream.Stream.generate(UUID::randomUUID).limit(101).toList();

		assertThatThrownBy(() -> actionItemService.findByRequests(tooMany, organizationId, null, UUID.randomUUID()))
				.isInstanceOf(InvalidRequestException.class);
		verify(actionItemRepository, never())
				.findByMentorshipRequestIdInAndMentorshipRequestOrganizationIdOrderByCreatedAtDesc(any(), any());
	}

	private static Organization organization(UUID id, String name) {
		Organization organization = new Organization();
		organization.setId(id);
		organization.setName(name);
		return organization;
	}

	/** A member of the startup's team, as the account lookup sees them. */
	private UUID onTeam(Organization organization) {
		AppUser member = user(UUID.randomUUID(), "Ekip Üyesi");
		member.setOrganization(organization);
		when(domainLookupService.requireUser(member.getId())).thenReturn(member);
		return member.getId();
	}

	/** A member of the startup's team, as the startup access rules see them. */
	private UUID teamMemberOf(Organization organization) {
		AppUser member = user(UUID.randomUUID(), "Ekip Üyesi");
		member.setOrganization(organization);
		when(domainLookupService.requireUser(member.getId())).thenReturn(member);
		when(startupAccessService.isTeamOrStaff(member, organization.getId())).thenReturn(true);
		return member.getId();
	}

	private static AppUser user(UUID id, String fullName) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setFullName(fullName);
		return user;
	}

	@Test
	void aSignedInCallerReadsOnlyTheirOwnStartupsAndOwnRequestsItems() {
		UUID foreign = UUID.randomUUID();
		UUID caller = UUID.randomUUID();
		when(startupAccessService.requireTeamOrStaff(caller, foreign))
				.thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
		when(domainLookupService.requireUser(caller)).thenReturn(new AppUser());

		assertThatThrownBy(() -> actionItemService.findByOrganization(foreign, caller))
				.isInstanceOf(ResponseStatusException.class);
		assertThatThrownBy(() -> actionItemService.findByRequests(List.of(UUID.randomUUID()), foreign, null, caller))
				.isInstanceOf(ResponseStatusException.class);
		assertThatThrownBy(() -> actionItemService.findByRequests(List.of(UUID.randomUUID()), null,
				UUID.randomUUID(), caller))
				.isInstanceOf(ResponseStatusException.class);

		verifyNoInteractions(actionItemRepository);
	}

	@Test
	void onlyTheStartupsTeamWorksItsItemsOff() {
		UUID organizationId = UUID.randomUUID();
		AppUser outsider = new AppUser();
		outsider.setId(UUID.randomUUID());
		outsider.setOrganization(organization(UUID.randomUUID(), "Başka"));
		when(domainLookupService.requireUser(outsider.getId())).thenReturn(outsider);

		assertThatThrownBy(() -> actionItemService.update(UUID.randomUUID(), organizationId, null, outsider.getId(),
				new UpdateActionItemRequest(null, null, null, ActionItemStatus.COMPLETED, null, null)))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

		verifyNoInteractions(actionItemRepository);
	}

	@Test
	void aCallerAddsItemsOnlyForTheirOwnStartup() {
		UUID organizationId = UUID.randomUUID();
		AppUser outsider = new AppUser();
		outsider.setId(UUID.randomUUID());
		when(domainLookupService.requireUser(outsider.getId())).thenReturn(outsider);
		when(startupAccessService.isTeamOrStaff(outsider, organizationId)).thenReturn(false);

		assertThatThrownBy(() -> actionItemService.create(outsider.getId(), new CreateActionItemRequest(
				organizationId, null, null, outsider.getId(), "Görev", null, null)))
				.isInstanceOf(ResponseStatusException.class);

		verifyNoInteractions(actionItemRepository);
	}

	@Test
	void aTeamMemberWorksOffTheirOwnStartupsItemWithoutNamingIt() {
		UUID organizationId = UUID.randomUUID();
		Organization team = organization(organizationId, "Teknokent");
		AppUser member = new AppUser();
		member.setId(UUID.randomUUID());
		member.setOrganization(team);
		UUID itemId = UUID.randomUUID();
		when(domainLookupService.requireUser(member.getId())).thenReturn(member);
		when(actionItemRepository.findByIdAndOrganizationId(itemId, organizationId)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> actionItemService.update(itemId, null, null, member.getId(),
				new UpdateActionItemRequest(null, null, null, ActionItemStatus.COMPLETED, null, null)))
				.isInstanceOf(ResourceNotFoundException.class);

		verify(actionItemRepository).findByIdAndOrganizationId(itemId, organizationId);
	}
}
