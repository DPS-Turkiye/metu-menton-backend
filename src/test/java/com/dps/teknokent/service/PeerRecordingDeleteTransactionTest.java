package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingAssistantShare;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingAssistantShareRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;

/** Not {@code @Transactional}: what a delete leaves behind is only visible once its own transaction has committed. */
@SpringBootTest
class PeerRecordingDeleteTransactionTest {

	@Autowired
	private PeerRecordingService recordingService;
	@Autowired
	private MeetingAssistantShareRepository shareRepository;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private MentorshipRequestRepository requestRepository;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@MockitoBean
	private PeerMentoringService peerMentoringService;
	@MockitoBean
	private ObjectStorage objectStorage;

	private AppUser mentor;
	private AppUser mentee;
	private Organization team;
	private MentorshipRequest request;
	private Meeting session;

	@BeforeEach
	void setUp() {
		mentor = student("Mert Demir");
		mentee = student("Ayşe Yıldız");
		team = new Organization();
		team.setName("Ayşe Yıldız");
		team = organizationRepository.saveAndFlush(team);
		request = new MentorshipRequest();
		request.setRequester(mentee);
		request.setMentor(mentor);
		request.setOrganization(team);
		request.setRequestedForName(mentee.getFullName());
		request.setSupportArea("CAREER_INTERNSHIP");
		request.setSummary("Staj başvurusu");
		request.setUrgency(MentorshipRequestUrgency.NOT_URGENT);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		request = requestRepository.saveAndFlush(request);
		Instant at = Instant.now().minus(Duration.ofDays(1));
		session = new Meeting();
		session.setOrganization(team);
		session.setMentor(mentor);
		session.setMentorshipRequest(request);
		session.setScheduledAt(at);
		session.setDurationMinutes(45);
		session.setStatus(MeetingStatus.COMPLETED);
		session.setMeetLink("https://meet.google.com/abc-defg-hij");
		session.setRecordConsentMentorAt(at.minus(Duration.ofDays(1)));
		session.setRecordConsentMenteeAt(at.minus(Duration.ofDays(1)));
		session.setBotDispatchedAt(at.minus(Duration.ofMinutes(5)));
		session = meetingRepository.saveAndFlush(session);
		MeetingAssistantShare share = MeetingAssistantShare.emptyFor(session);
		share.setTranscriptS3Key("meetings/" + session.getId() + "/transcript.json");
		shareRepository.saveAndFlush(share);
		when(peerMentoringService.requireStudent(mentee.getId())).thenReturn(mentee);
		when(objectStorage.isConfigured()).thenReturn(true);
	}

	@AfterEach
	void tearDown() {
		shareRepository.findByMeetingId(session.getId()).ifPresent(shareRepository::delete);
		meetingRepository.deleteById(session.getId());
		requestRepository.deleteById(request.getId());
		organizationRepository.deleteById(team.getId());
		userRepository.deleteById(mentee.getId());
		userRepository.deleteById(mentor.getId());
	}

	@Test
	void aDeletedRecordingsStoredFilesAndRowAreGoneOnceTheDeleteHasCommitted() {
		recordingService.delete(mentee.getId(), session.getId());

		assertThat(shareRepository.findByMeetingId(session.getId())).isEmpty();
		verify(objectStorage).delete("meetings/" + session.getId() + "/transcript.json");
		assertThat(meetingRepository.findById(session.getId())).get()
				.extracting(Meeting::getRecordingDeletedAt).isNotNull();
	}

	@Test
	void aFileThatCannotBeRemovedLeavesTheRecordingAsItWasToDeleteAgain() {
		doThrow(new IllegalStateException("storage down")).when(objectStorage).delete(anyString());

		assertThatThrownBy(() -> recordingService.delete(mentee.getId(), session.getId()))
				.isInstanceOf(IllegalStateException.class);

		assertThat(shareRepository.findByMeetingId(session.getId())).isPresent();
		assertThat(meetingRepository.findById(session.getId())).get()
				.extracting(Meeting::getRecordingDeletedAt).isNull();
	}

	private AppUser student(String name) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@recording.test");
		user.setRole(UserRole.MENTEE);
		return userRepository.saveAndFlush(user);
	}
}
