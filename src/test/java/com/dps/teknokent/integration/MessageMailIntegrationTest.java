package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.PostMentorMessageRequest;
import com.dps.teknokent.dto.requests.ReplyToMentorshipRequest;
import com.dps.teknokent.dto.requests.SendCoordinatorMessageRequest;
import com.dps.teknokent.dto.requests.UpdateNotificationPreferencesRequest;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.CoordinatorConversation;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.CoordinatorConversationRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.service.CoordinatorConversationService;
import com.dps.teknokent.service.MailTransport;
import com.dps.teknokent.service.MentorshipRequestService;
import com.dps.teknokent.service.NotificationPreferenceService;

@SpringBootTest(properties = {
		"app.edition=ODTU",
		"app.mail.from=hocam@example.invalid",
		"app.mail.public-url=https://hocam.example.invalid"
})
class MessageMailIntegrationTest {

	private static final String FROM = "hocam@example.invalid";

	@Autowired
	private MentorshipRequestService mentorshipRequestService;
	@Autowired
	private CoordinatorConversationService coordinatorConversationService;
	@Autowired
	private NotificationPreferenceService preferenceService;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private ProgramRepository programRepository;
	@Autowired
	private MentorshipRequestRepository requestRepository;
	@Autowired
	private CoordinatorConversationRepository conversationRepository;

	@MockitoBean
	private MailTransport mailTransport;

	private AppUser coordinator;
	private AppUser mentor;
	private AppUser student;
	private Organization personalTeam;
	private Program peerProgram;

	@BeforeEach
	void setUp() {
		reset(mailTransport);
		when(mailTransport.readyWith(FROM)).thenReturn(true);
		when(mailTransport.send(anyString(), anyString(), anyString(), anyString())).thenReturn(true);

		coordinator = saveUser("Sena Koray", UserRole.COORDINATOR, null);
		mentor = saveUser("Leyla Aksoy", UserRole.MENTOR, null);
		personalTeam = new Organization();
		personalTeam.setName("Personal-" + UUID.randomUUID());
		personalTeam = organizationRepository.saveAndFlush(personalTeam);
		student = saveUser("Deniz Ak", UserRole.MENTEE, personalTeam);

		peerProgram = new Program();
		peerProgram.setId(UUID.randomUUID());
		peerProgram.setName("Akran 2026-" + UUID.randomUUID());
		peerProgram.setProgramType(ProgramType.PEER_MENTORING);
		peerProgram.setCreatedBy(coordinator.getId());
		peerProgram.setCreatedAt(Instant.now());
		peerProgram.setStatus(ProgramStatus.ACTIVE);
		peerProgram = programRepository.saveAndFlush(peerProgram);
	}

	@Test
	void peerRequestMessagesMailSenderNameWithoutLeakingBodyAndDeduplicateUntilRead() {
		MentorshipRequest request = savePeerRequest();
		String secretBody = "Gizli telefon numaram 555-0199";

		mentorshipRequestService.reply(request.getId(), new ReplyToMentorshipRequest(student.getId(), secretBody));
		mentorshipRequestService.reply(request.getId(),
				new ReplyToMentorshipRequest(student.getId(), "İkinci okunmamış mesaj"));

		ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
		verify(mailTransport, timeout(2000).times(1)).send(eq(FROM), eq(mentor.getEmail()), subject.capture(),
				body.capture());
		assertThat(subject.getValue()).contains("Deniz Ak");
		assertThat(body.getValue())
				.contains("Deniz Ak")
				.contains("https://hocam.example.invalid/student/peer-mentoring?side=mentor")
				.doesNotContain(secretBody);

		// Reading re-opens mail for the next message.
		mentorshipRequestService.markRead(request.getId(), mentor.getId());
		mentorshipRequestService.reply(request.getId(), new ReplyToMentorshipRequest(student.getId(), "Üçüncü mesaj"));

		verify(mailTransport, timeout(2000).times(2)).send(eq(FROM), eq(mentor.getEmail()), anyString(), anyString());

		// Mentor replying mails the student with the mentor's name and peer tab link.
		mentorshipRequestService.postMentorMessage(request.getId(),
				new PostMentorMessageRequest(mentor.getId(), "Özel mentor notu"));

		ArgumentCaptor<String> menteeSubject = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> menteeBody = ArgumentCaptor.forClass(String.class);
		verify(mailTransport, timeout(2000).times(1)).send(eq(FROM), eq(student.getEmail()), menteeSubject.capture(),
				menteeBody.capture());
		assertThat(menteeSubject.getValue()).contains("Leyla Aksoy");
		assertThat(menteeBody.getValue())
				.contains("Leyla Aksoy")
				.contains("https://hocam.example.invalid/student/peer-mentoring?tab=mine")
				.doesNotContain("Özel mentor notu");
	}

	@Test
	void respectsMessageNotificationPreferenceAndDisabledTransport() {
		MentorshipRequest request = savePeerRequest();
		preferenceService.update(mentor.getId(),
				new UpdateNotificationPreferencesRequest(false, true, true, true, false, true));

		mentorshipRequestService.reply(request.getId(), new ReplyToMentorshipRequest(student.getId(), "Merhaba"));

		verify(mailTransport, never()).send(eq(FROM), eq(mentor.getEmail()), anyString(), anyString());

		// Turning transport off prevents sending even when preferences allow messages.
		when(mailTransport.readyWith(FROM)).thenReturn(false);
		mentorshipRequestService.postMentorMessage(request.getId(),
				new PostMentorMessageRequest(mentor.getId(), "Merhaba"));

		verify(mailTransport, never()).send(eq(FROM), eq(student.getEmail()), anyString(), anyString());
	}

	@Test
	void coordinatorConversationMailsCounterpartWithSenderNameAndNoRawBody() {
		CoordinatorConversation conversation = new CoordinatorConversation();
		conversation.setId(UUID.randomUUID());
		conversation.setProgramId(peerProgram.getId());
		conversation.setMentorId(mentor.getId());
		conversation.setCreatedAt(Instant.now().minusSeconds(3600));
		conversationRepository.saveAndFlush(conversation);

		coordinatorConversationService.send(coordinator.getId(), conversation.getId(),
				new SendCoordinatorMessageRequest(null, "Hassas koordinatör mesajı"));
		coordinatorConversationService.send(coordinator.getId(), conversation.getId(),
				new SendCoordinatorMessageRequest(null, "Aynı grupta ikinci mesaj"));

		ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
		verify(mailTransport, timeout(2000).times(1)).send(eq(FROM), eq(mentor.getEmail()), subject.capture(),
				body.capture());
		assertThat(subject.getValue()).contains("Sena Koray");
		assertThat(body.getValue())
				.contains("Sena Koray")
				.contains("https://hocam.example.invalid/mentor-dashboard/messages?conversation="
						+ conversation.getId())
				.doesNotContain("Hassas koordinatör mesajı");
	}

	@Test
	void coordinatorTeamMessageMailsApprovedMembersAndSkipsUnapproved() {
		AppUser approvedTeammate = saveUser("Can Er", UserRole.MENTEE, personalTeam);
		AppUser pendingTeammate = saveUser("Ece Tan", UserRole.MENTEE, personalTeam);
		pendingTeammate.setStatus(UserAccountStatus.PENDING);
		userRepository.saveAndFlush(pendingTeammate);

		CoordinatorConversation conversation = new CoordinatorConversation();
		conversation.setId(UUID.randomUUID());
		conversation.setProgramId(peerProgram.getId());
		conversation.setOrganizationId(personalTeam.getId());
		conversation.setCreatedAt(Instant.now().minusSeconds(3600));
		conversationRepository.saveAndFlush(conversation);

		coordinatorConversationService.send(coordinator.getId(), conversation.getId(),
				new SendCoordinatorMessageRequest(null, "Takıma gizli not"));

		verify(mailTransport, timeout(2000).times(1)).send(eq(FROM), eq(student.getEmail()), anyString(), anyString());
		verify(mailTransport, timeout(2000).times(1)).send(eq(FROM), eq(approvedTeammate.getEmail()), anyString(),
				anyString());
		verify(mailTransport, never()).send(eq(FROM), eq(pendingTeammate.getEmail()), anyString(), anyString());
		verify(mailTransport, never()).send(eq(FROM), eq(coordinator.getEmail()), anyString(), anyString());
	}

	@Test
	void mailTransportFailureNeverRollsBackSavedMessage() {
		MentorshipRequest request = savePeerRequest();
		when(mailTransport.send(anyString(), anyString(), anyString(), anyString()))
				.thenThrow(new IllegalStateException("SES outage"));

		var response = mentorshipRequestService.reply(request.getId(),
				new ReplyToMentorshipRequest(student.getId(), "Mesaj kaydedilmeli"));

		assertThat(response.messages()).hasSize(1);
		verify(mailTransport, timeout(2000).times(1)).send(eq(FROM), eq(mentor.getEmail()), anyString(), anyString());
	}

	private MentorshipRequest savePeerRequest() {
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(student);
		request.setOrganization(personalTeam);
		request.setMentor(mentor);
		request.setProgram(peerProgram);
		request.setRequestedForName(student.getFullName());
		request.setSupportArea("CAREER_INTERNSHIP");
		request.setSummary("CV desteği");
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		return requestRepository.saveAndFlush(request);
	}

	private AppUser saveUser(String fullName, UserRole role, Organization organization) {
		AppUser user = new AppUser();
		user.setFullName(fullName);
		user.setEmail(UUID.randomUUID() + "@example.invalid");
		user.setRole(role);
		user.setStatus(UserAccountStatus.APPROVED);
		user.setPreferredLanguage(AppLanguage.TR);
		user.setOrganization(organization);
		return userRepository.saveAndFlush(user);
	}
}
