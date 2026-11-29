package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.dps.teknokent.domain.MeetingRoomEventType;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MeetingTodoSource;
import com.dps.teknokent.dto.requests.CreateMeetingTodoRequest;
import com.dps.teknokent.dto.requests.UpdateMeetingNoteRequest;
import com.dps.teknokent.dto.requests.UpdateMeetingTodoRequest;
import com.dps.teknokent.dto.responses.MeetingNoteResponse;
import com.dps.teknokent.dto.responses.MeetingReportActionItem;
import com.dps.teknokent.dto.responses.MeetingRoomEvent;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingNote;
import com.dps.teknokent.entity.MeetingTodo;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MeetingNoteRepository;
import com.dps.teknokent.repository.MeetingTodoRepository;

@ExtendWith(MockitoExtension.class)
class MeetingNoteServiceTest {

	@Mock
	private DomainLookupService domainLookupService;
	@Mock
	private MeetingNoteRepository meetingNoteRepository;
	@Mock
	private MeetingTodoRepository meetingTodoRepository;
	@Mock
	private MeetingRealtimePublisher realtimePublisher;

	private final UUID meetingId = UUID.fromString("00000000-0000-0000-0000-000000000301");
	private final UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000101");
	private final UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000201");

	private MeetingNoteService service() {
		return new MeetingNoteService(
				domainLookupService,
				meetingNoteRepository,
				meetingTodoRepository,
				realtimePublisher);
	}

	@Test
	void returnsAnEmptyNoteWithoutPersistingTheFirstTimeAMeetingIsOpened() {
		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting());
		when(meetingNoteRepository.findByMeetingId(meetingId)).thenReturn(Optional.empty());
		when(domainLookupService.requireUser(userId)).thenReturn(user());

		MeetingNoteResponse response = service().findNote(meetingId, organizationId, userId);

		assertThat(response.content()).isEmpty();
		assertThat(response.version()).isZero();
		verify(meetingNoteRepository, never()).saveAndFlush(any(MeetingNote.class));
	}

	@Test
	void hidesMeetingsThatBelongToAnotherOrganization() {
		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting());

		assertThatThrownBy(() -> service().findNote(meetingId, UUID.randomUUID(), userId))
				.isInstanceOf(ResourceNotFoundException.class);
	}

	@Test
	void storesTheLatestSnapshotWithoutBroadcastingTheWholeNote() {
		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting());
		when(domainLookupService.requireUser(userId)).thenReturn(user());
		when(meetingNoteRepository.findByMeetingId(meetingId)).thenReturn(Optional.of(note(3L, "old")));
		when(meetingNoteRepository.saveAndFlush(any(MeetingNote.class))).thenAnswer(returnsArgument());

		MeetingNoteResponse response = service().updateNote(
				meetingId,
				userId,
				new UpdateMeetingNoteRequest(organizationId, userId, "<p>new</p>"));

		assertThat(response.content()).isEqualTo("<p>new</p>");
		assertThat(response.version()).isEqualTo(4L);
		assertThat(response.updatedByName()).isEqualTo("Elif Demir");

		verify(realtimePublisher, never()).publish(any(), any());
	}

	@Test
	void keepsTheNewestSnapshotWhenTwoClientsSaveInAnyOrder() {
		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting());
		when(domainLookupService.requireUser(userId)).thenReturn(user());
		when(meetingNoteRepository.findByMeetingId(meetingId)).thenReturn(Optional.of(note(5L, "current")));
		when(meetingNoteRepository.saveAndFlush(any(MeetingNote.class))).thenAnswer(returnsArgument());

		MeetingNoteResponse response = service().updateNote(
				meetingId,
				userId,
				new UpdateMeetingNoteRequest(organizationId, userId, "<p>merged</p>"));

		assertThat(response.content()).isEqualTo("<p>merged</p>");
		assertThat(response.version()).isEqualTo(6L);
	}

	@Test
	void addsNewTodosToTheEndOfTheList() {
		Meeting meeting = meeting();
		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting);
		when(domainLookupService.requireUser(userId)).thenReturn(user());
		when(meetingTodoRepository.countByMeetingId(meetingId)).thenReturn(2L);
		when(meetingTodoRepository.saveAndFlush(any(MeetingTodo.class))).thenAnswer(returnsArgument());
		when(meetingTodoRepository.findByMeetingIdOrderByDisplayOrderAsc(meetingId))
				.thenReturn(List.of(MeetingTodo.of(meeting, "Demo hazirla", user(), 2)));

		service().createTodo(meetingId, userId,
				new CreateMeetingTodoRequest(organizationId, userId, "  Demo hazirla  "));

		ArgumentCaptor<MeetingTodo> saved = ArgumentCaptor.forClass(MeetingTodo.class);
		verify(meetingTodoRepository).saveAndFlush(saved.capture());
		assertThat(saved.getValue().getTitle()).isEqualTo("Demo hazirla");
		assertThat(saved.getValue().getDisplayOrder()).isEqualTo(2);
		assertThat(saved.getValue().getDone()).isFalse();

		ArgumentCaptor<MeetingRoomEvent> event = ArgumentCaptor.forClass(MeetingRoomEvent.class);
		verify(realtimePublisher).publish(eq(meetingId), event.capture());
		assertThat(event.getValue().type()).isEqualTo(MeetingRoomEventType.TODOS_UPDATED);
		assertThat(event.getValue().todos()).hasSize(1);
	}

	@Test
	void aSignedInCallerCannotReadAnotherTeamsNoteOrTodosByNamingItsStartup() {
		AppUser outsider = outsider();
		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting());
		when(domainLookupService.requireUser(outsider.getId())).thenReturn(outsider);

		assertThatThrownBy(() -> service().findNote(meetingId, organizationId, outsider.getId()))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> service().findTodos(meetingId, organizationId, outsider.getId()))
				.isInstanceOf(ResourceNotFoundException.class);
		verifyNoInteractions(meetingNoteRepository, meetingTodoRepository);
	}

	@Test
	void someoneOutsideTheTeamCannotWriteTheNoteOrChangeItsTodos() {
		AppUser outsider = outsider();
		UUID todoId = UUID.randomUUID();
		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting());
		when(domainLookupService.requireUser(outsider.getId())).thenReturn(outsider);

		assertThatThrownBy(() -> service().updateNote(meetingId, outsider.getId(),
				new UpdateMeetingNoteRequest(organizationId, outsider.getId(), "<p>üzerine yaz</p>")))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> service().createTodo(meetingId, outsider.getId(),
				new CreateMeetingTodoRequest(organizationId, outsider.getId(), "Sahte görev")))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> service().updateTodo(meetingId, todoId, outsider.getId(),
				new UpdateMeetingTodoRequest(organizationId, null, true)))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> service().deleteTodo(meetingId, todoId, organizationId, outsider.getId()))
				.isInstanceOf(ResourceNotFoundException.class);
		verifyNoInteractions(meetingNoteRepository, meetingTodoRepository, realtimePublisher);
	}

	// The browser does not name the startup: the meeting's own is meant, and the caller must still be in it.
	@Test
	void aCallerMayLeaveTheStartupOutButMustTakePartInTheMeeting() {
		AppUser outsider = outsider();
		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting());
		when(domainLookupService.requireUser(outsider.getId())).thenReturn(outsider);

		assertThatThrownBy(() -> service().findNote(meetingId, null, outsider.getId()))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> service().createTodo(meetingId, outsider.getId(),
				new CreateMeetingTodoRequest(null, null, "Sahte görev")))
				.isInstanceOf(ResourceNotFoundException.class);

		Meeting meeting = meeting();
		meeting.setMentor(outsider);
		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting);
		when(meetingTodoRepository.findByMeetingIdOrderByDisplayOrderAsc(meetingId)).thenReturn(List.of());
		assertThat(service().findTodos(meetingId, null, outsider.getId())).isEmpty();
	}

	@Test
	void theMeetingsMentorCanReadItsTodos() {
		Meeting meeting = meeting();
		AppUser mentor = outsider();
		meeting.setMentor(mentor);
		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting);
		when(domainLookupService.requireUser(mentor.getId())).thenReturn(mentor);
		when(meetingTodoRepository.findByMeetingIdOrderByDisplayOrderAsc(meetingId)).thenReturn(List.of());

		assertThat(service().findTodos(meetingId, organizationId, mentor.getId())).isEmpty();
	}

	@Test
	void aTeamMemberTicksOffATodo() {
		Meeting meeting = meeting();
		MeetingTodo todo = MeetingTodo.of(meeting, "Demo hazirla", user(), 0);
		UUID todoId = UUID.randomUUID();
		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting);
		when(domainLookupService.requireUser(userId)).thenReturn(user());
		when(meetingTodoRepository.findByIdAndMeetingId(todoId, meetingId)).thenReturn(Optional.of(todo));
		when(meetingTodoRepository.findByMeetingIdOrderByDisplayOrderAsc(meetingId)).thenReturn(List.of(todo));

		service().updateTodo(meetingId, todoId, userId, new UpdateMeetingTodoRequest(organizationId, null, true));

		assertThat(todo.getDone()).isTrue();
	}

	private static <T> org.mockito.stubbing.Answer<T> returnsArgument() {
		return invocation -> invocation.getArgument(0);
	}

	@Test
	void addsTheReportsActionItemsAsEditableAiTasksWithoutRepeatingOnes() {
		Meeting meeting = meeting();
		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting);
		MeetingTodo typed = MeetingTodo.of(meeting, "Pitch deck güncelle", null, 0);
		when(meetingTodoRepository.findByMeetingIdOrderByDisplayOrderAsc(meetingId)).thenReturn(List.of(typed));
		List<MeetingReportActionItem> items = List.of(
				new MeetingReportActionItem("Ayşe", "Finansal modeli tamamla", "3 Ekim"),
				new MeetingReportActionItem(null, "Kullanıcı görüşmelerini planla", null),
				new MeetingReportActionItem("", " pitch deck güncelle ", ""),
				new MeetingReportActionItem("Kerem", "", null));

		service().addReportActionItems(meetingId, items);

		ArgumentCaptor<MeetingTodo> saved = ArgumentCaptor.forClass(MeetingTodo.class);
		verify(meetingTodoRepository, times(2)).save(saved.capture());
		assertThat(saved.getAllValues()).extracting(MeetingTodo::getTitle)
				.containsExactly("Finansal modeli tamamla — Ayşe · 3 Ekim", "Kullanıcı görüşmelerini planla");
		assertThat(saved.getAllValues()).extracting(MeetingTodo::getDisplayOrder).containsExactly(1, 2);
		assertThat(saved.getAllValues()).allSatisfy(todo -> {
			assertThat(todo.getSource()).isEqualTo(MeetingTodoSource.AI);
			assertThat(todo.getDone()).isFalse();
			assertThat(todo.getCreatedBy()).isNull();
		});
		verify(realtimePublisher).publish(eq(meetingId), any(MeetingRoomEvent.class));
	}

	@Test
	void aReportWithoutActionItemsLeavesTheListAlone() {
		service().addReportActionItems(meetingId, List.of());
		service().addReportActionItems(meetingId, null);

		verifyNoInteractions(meetingTodoRepository, realtimePublisher);
	}

	private Meeting meeting() {
		Organization organization = new Organization();
		organization.setId(organizationId);
		organization.setName("Teknokent");

		Meeting meeting = new Meeting();
		meeting.setId(meetingId);
		meeting.setOrganization(organization);
		meeting.setScheduledAt(Instant.parse("2026-09-15T16:00:00Z"));
		meeting.setDurationMinutes(45);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		return meeting;
	}

	private AppUser user() {
		AppUser user = new AppUser();
		user.setId(userId);
		user.setFullName("Elif Demir");
		user.setOrganization(meeting().getOrganization());
		return user;
	}

	private AppUser outsider() {
		Organization elsewhere = new Organization();
		elsewhere.setId(UUID.randomUUID());
		AppUser outsider = new AppUser();
		outsider.setId(UUID.randomUUID());
		outsider.setFullName("Başka Ekip");
		outsider.setOrganization(elsewhere);
		return outsider;
	}

	private MeetingNote note(long version, String content) {
		MeetingNote note = MeetingNote.emptyFor(meeting());
		note.setId(UUID.randomUUID());
		note.setVersion(version);
		note.setContent(content);
		return note;
	}
}
