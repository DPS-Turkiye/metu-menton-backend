package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeastOnce;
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
import com.dps.teknokent.domain.OutgoingMail;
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
import com.dps.teknokent.service.MailUnsubscribeService;
import com.dps.teknokent.service.MentorshipRequestService;
import com.dps.teknokent.service.NotificationPreferenceService;

@SpringBootTest(properties = {
		"app.edition=ODTU",
		"app.mail.from=hocam@example.invalid",
		"app.mail.from-name=hocam",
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
	private MailUnsubscribeService unsubscribeService;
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
		when(mailTransport.send(any(OutgoingMail.class))).thenReturn(true);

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

		OutgoingMail subjectMail = lastMailTo(mentor.getEmail(), 1);
		assertThat(subjectMail.subject()).contains("Deniz Ak");
		assertThat(subjectMail.body())
				.contains("Deniz Ak")
				.contains("https://hocam.example.invalid/student/peer-mentoring?as=MENTOR")
				.doesNotContain(secretBody);

		// Reading re-opens mail for the next message.
		mentorshipRequestService.markRead(request.getId(), mentor.getId());
		mentorshipRequestService.reply(request.getId(), new ReplyToMentorshipRequest(student.getId(), "Üçüncü mesaj"));

		verify(mailTransport, timeout(2000).times(2)).send(mailTo(mentor.getEmail()));

		// Mentor replying mails the student with the mentor's name and peer tab link.
		mentorshipRequestService.postMentorMessage(request.getId(),
				new PostMentorMessageRequest(mentor.getId(), "Özel mentor notu"));

		OutgoingMail menteeSubjectMail = lastMailTo(student.getEmail(), 1);
		assertThat(menteeSubjectMail.subject()).contains("Leyla Aksoy");
		assertThat(menteeSubjectMail.body())
				.contains("Leyla Aksoy")
				.contains("https://hocam.example.invalid/student/peer-mentoring?tab=mine")
				.doesNotContain("Özel mentor notu");
	}

	@Test
	void respectsMessageNotificationPreferenceAndDisabledTransport() {
		MentorshipRequest request = savePeerRequest();
		preferenceService.update(mentor.getId(),
				new UpdateNotificationPreferencesRequest(false, true, true, true, false, true, null));

		mentorshipRequestService.reply(request.getId(), new ReplyToMentorshipRequest(student.getId(), "Merhaba"));

		verify(mailTransport, never()).send(mailTo(mentor.getEmail()));

		// Turning transport off prevents sending even when preferences allow messages.
		when(mailTransport.readyWith(FROM)).thenReturn(false);
		mentorshipRequestService.postMentorMessage(request.getId(),
				new PostMentorMessageRequest(mentor.getId(), "Merhaba"));

		verify(mailTransport, never()).send(mailTo(student.getEmail()));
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

		OutgoingMail subjectMail = lastMailTo(mentor.getEmail(), 1);
		assertThat(subjectMail.subject()).contains("Sena Koray");
		assertThat(subjectMail.body())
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

		verify(mailTransport, timeout(2000).times(1)).send(mailTo(student.getEmail()));
		verify(mailTransport, timeout(2000).times(1)).send(mailTo(approvedTeammate.getEmail()));
		verify(mailTransport, never()).send(mailTo(pendingTeammate.getEmail()));
		verify(mailTransport, never()).send(mailTo(coordinator.getEmail()));
	}

	@Test
	void mailTransportFailureNeverRollsBackSavedMessage() {
		MentorshipRequest request = savePeerRequest();
		when(mailTransport.send(any(OutgoingMail.class)))
				.thenThrow(new IllegalStateException("SES outage"));

		var response = mentorshipRequestService.reply(request.getId(),
				new ReplyToMentorshipRequest(student.getId(), "Mesaj kaydedilmeli"));

		assertThat(response.messages()).hasSize(1);
		verify(mailTransport, timeout(2000).times(1)).send(mailTo(mentor.getEmail()));
	}

	@Test
	void everyMessageMailCarriesAOneClickUnsubscribeThatStopsTheNextOne() {
		MentorshipRequest request = savePeerRequest();

		mentorshipRequestService.reply(request.getId(), new ReplyToMentorshipRequest(student.getId(), "Merhaba"));

		OutgoingMail first = lastMailTo(mentor.getEmail(), 1);
		assertThat(first.fromName()).isEqualTo("hocam");
		assertThat(first.headers()).containsEntry("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
		String header = first.headers().get("List-Unsubscribe");
		assertThat(header).startsWith("<https://hocam.example.invalid/api/email-center/unsubscribe?token=");
		String token = header.substring(header.indexOf("token=") + "token=".length(), header.length() - 1);
		assertThat(first.body()).contains("https://hocam.example.invalid/unsubscribe?token=" + token);

		unsubscribeService.unsubscribe(token);
		mentorshipRequestService.markRead(request.getId(), mentor.getId());
		mentorshipRequestService.reply(request.getId(), new ReplyToMentorshipRequest(student.getId(), "Tekrar"));

		verify(mailTransport, timeout(500).times(1)).send(mailTo(mentor.getEmail()));
		assertThat(preferenceService.get(mentor.getId()).emails()).isFalse();
		assertThat(preferenceService.get(mentor.getId()).messages()).isTrue();
	}

	/** Waits for this many mails to the address, then answers the last of them. */
	private OutgoingMail lastMailTo(String address, int count) {
		verify(mailTransport, timeout(2000).times(count)).send(mailTo(address));
		ArgumentCaptor<OutgoingMail> sent = ArgumentCaptor.forClass(OutgoingMail.class);
		verify(mailTransport, atLeastOnce()).send(sent.capture());
		return sent.getAllValues().stream().filter(mail -> address.equals(mail.to())).reduce((first, last) -> last)
				.orElseThrow();
	}

	private static OutgoingMail mailTo(String address) {
		return argThat(mail -> mail != null && FROM.equals(mail.fromAddress()) && address.equals(mail.to()));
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
