package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.OrganizationRepository;

/** Not {@code @Transactional}: each step runs and commits in its own transaction, through the locked queries. */
@SpringBootTest
class TranscriptFetchRetryTransactionTest {

	@Autowired
	private TranscriptFetchRetry fetchRetry;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private AppUserRepository userRepository;

	private AppUser mentor;
	private Organization team;
	private Meeting held;
	private Meeting later;

	@BeforeEach
	void setUp() {
		mentor = new AppUser();
		mentor.setFullName("Mert Demir");
		mentor.setEmail(UUID.randomUUID() + "@retry.test");
		mentor.setRole(UserRole.MENTEE);
		mentor = userRepository.saveAndFlush(mentor);
		team = new Organization();
		team.setName("Retry Team");
		team = organizationRepository.saveAndFlush(team);
		held = meeting(Instant.now().minus(Duration.ofHours(2)));
		later = meeting(Instant.now().minus(Duration.ofHours(1)));
	}

	@AfterEach
	void tearDown() {
		meetingRepository.deleteAllById(List.of(held.getId(), later.getId()));
		organizationRepository.deleteById(team.getId());
		userRepository.deleteById(mentor.getId());
	}

	@Test
	void aFailedTryComesDueIsLeasedWhileItRunsAndIsClearedOnceTheTranscriptCame() {
		Instant failedAt = Instant.now();
		fetchRetry.failed(List.of(held.getId(), later.getId()), failedAt);

		Meeting waiting = meetingRepository.findById(held.getId()).orElseThrow();
		assertThat(waiting.getTranscriptAttempts()).isEqualTo(1);
		assertThat(waiting.getTranscriptRetryAt()).isEqualTo(failedAt.plus(TranscriptFetchRetry.FIRST_WAIT));

		Instant due = failedAt.plus(Duration.ofMinutes(2));
		assertThat(fetchRetry.takeDue(due)).extracting(TranscriptFetchRetry.Due::meetingId)
				.containsExactlyInAnyOrder(held.getId(), later.getId());
		// Leased: the next tick finds nothing until the lease runs out.
		assertThat(fetchRetry.takeDue(due.plus(Duration.ofMinutes(1)))).isEmpty();
		assertThat(fetchRetry.takeDue(due.plus(TranscriptFetchRetry.LEASE))).hasSize(2);

		fetchRetry.done(List.of(held.getId()));
		Meeting cleared = meetingRepository.findById(held.getId()).orElseThrow();
		assertThat(cleared.getTranscriptRetryAt()).isNull();
		assertThat(cleared.getTranscriptAttempts()).isZero();
		assertThat(meetingRepository.findById(later.getId()).orElseThrow().getTranscriptRetryAt()).isNotNull();
	}

	private Meeting meeting(Instant at) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(team);
		meeting.setMentor(mentor);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(45);
		meeting.setStatus(MeetingStatus.COMPLETED);
		meeting.setMeetLink("https://meet.google.com/abc-defg-hij");
		return meetingRepository.saveAndFlush(meeting);
	}
}
