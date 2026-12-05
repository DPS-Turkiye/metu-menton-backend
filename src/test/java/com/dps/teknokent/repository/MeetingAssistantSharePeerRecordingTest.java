package com.dps.teknokent.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingAssistantShare;
import com.dps.teknokent.entity.Organization;

@SpringBootTest
@Transactional
class MeetingAssistantSharePeerRecordingTest {

	private static final Instant NOW = Instant.parse("2026-12-05T00:30:00Z");

	@Autowired
	private MeetingAssistantShareRepository shareRepository;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;

	private AppUser mentor;
	private Organization team;

	@BeforeEach
	void setUp() {
		mentor = new AppUser();
		mentor.setFullName("Leyla Aksoy");
		mentor.setEmail(UUID.randomUUID() + "@recording.test");
		mentor.setRole(UserRole.MENTOR);
		mentor = userRepository.saveAndFlush(mentor);
		team = new Organization();
		team.setName("Kişisel");
		team = organizationRepository.saveAndFlush(team);
	}

	@Test
	void findsEveryRecordingOlderThanTheCutOffWhateverItsConsentsSayNow() {
		Instant cutOff = NOW.minus(Duration.ofDays(90));
		MeetingAssistantShare agreed = shareOf(meeting(cutOff.minus(Duration.ofDays(1)), true, true));
		shareOf(meeting(cutOff.plus(Duration.ofDays(1)), true, true));
		// A consent cleared after the session (its link was changed) must not keep the recording.
		MeetingAssistantShare cleared = shareOf(meeting(cutOff.minus(Duration.ofDays(1)), false, false));

		assertThat(shareRepository.findRecordingsHeldBefore(cutOff)).extracting(MeetingAssistantShare::getId)
				.containsExactlyInAnyOrder(agreed.getId(), cleared.getId());
	}

	@Test
	void findsTheMeetingsOnAMeetCodeAroundATime() {
		Meeting near = meeting(NOW, false, false);
		near.setMeetLink("https://meet.google.com/abc-defg-hij");
		meetingRepository.saveAndFlush(near);
		Meeting cancelled = meeting(NOW, false, false);
		cancelled.setMeetLink("https://meet.google.com/abc-defg-hij");
		cancelled.setStatus(MeetingStatus.CANCELLED);
		meetingRepository.saveAndFlush(cancelled);

		assertThat(meetingRepository.findByMeetLinkContainingIgnoreCaseAndStatusNotAndScheduledAtBetween(
				"ABC-DEFG-HIJ", MeetingStatus.CANCELLED, NOW.minus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(1))))
				.extracting(Meeting::getId).containsExactly(near.getId());
	}

	@Test
	void readsTheSharesOfManyMeetingsAtOnce() {
		Meeting first = meeting(NOW, true, true);
		Meeting second = meeting(NOW, false, false);
		Meeting none = meeting(NOW, false, false);
		MeetingAssistantShare a = shareOf(first);
		MeetingAssistantShare b = shareOf(second);

		assertThat(shareRepository.findByMeetingIdIn(List.of(first.getId(), second.getId(), none.getId())))
				.extracting(MeetingAssistantShare::getId).containsExactlyInAnyOrder(a.getId(), b.getId());
	}

	@Test
	void locksAMeetingRowToChangeItsConsent() {
		Meeting session = meeting(NOW, true, false);

		assertThat(meetingRepository.findForUpdate(session.getId())).get().extracting(Meeting::getId)
				.isEqualTo(session.getId());
		assertThat(meetingRepository.findForUpdate(UUID.randomUUID())).isEmpty();
	}

	@Test
	void locksThePlannedMeetingsOnAMeetCodeForTheBotsClose() {
		Meeting planned = meeting(NOW, true, true);
		planned.setStatus(MeetingStatus.SCHEDULED);
		planned.setMeetLink("https://meet.google.com/abc-defg-hij");
		meetingRepository.saveAndFlush(planned);

		assertThat(meetingRepository.findByStatusAndMeetLinkContainingIgnoreCaseOrderByIdAsc(MeetingStatus.SCHEDULED,
				"ABC-DEFG-HIJ")).extracting(Meeting::getId).containsExactly(planned.getId());
	}

	private Meeting meeting(Instant at, boolean mentorAgreed, boolean menteeAgreed) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(team);
		meeting.setMentor(mentor);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(45);
		meeting.setStatus(MeetingStatus.COMPLETED);
		meeting.setRecordConsentMentorAt(mentorAgreed ? at.minus(Duration.ofDays(1)) : null);
		meeting.setRecordConsentMenteeAt(menteeAgreed ? at.minus(Duration.ofDays(1)) : null);
		return meetingRepository.saveAndFlush(meeting);
	}

	private MeetingAssistantShare shareOf(Meeting meeting) {
		MeetingAssistantShare share = MeetingAssistantShare.emptyFor(meeting);
		share.setTranscript("[]");
		return shareRepository.saveAndFlush(share);
	}
}
