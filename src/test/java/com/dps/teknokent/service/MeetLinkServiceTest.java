package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;

import jakarta.persistence.EntityManager;

@SpringBootTest
@Transactional
class MeetLinkServiceTest {

	private static final Instant NOW = Instant.parse("2026-11-25T07:00:00Z");
	private static final Instant TOMORROW = NOW.plus(Duration.ofDays(1));
	private static final String LINK = "https://meet.google.com/abc-mnop-xyz";

	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private MentorshipRequestRepository requestRepository;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private EntityManager entityManager;

	private final GoogleMeetClient google = mock(GoogleMeetClient.class);
	private AppUser mentor;
	private Organization team;
	private Organization otherTeam;

	@BeforeEach
	void setUp() {
		when(google.createMeeting()).thenReturn(LINK);
		mentor = user("Leyla Aksoy", UserRole.MENTOR);
		team = organization("Döngü");
		otherTeam = organization("Vega");
	}

	@Test
	void givesAnUpcomingMeetingWithoutALinkOne() {
		Meeting meeting = meeting(team, TOMORROW, MeetingStatus.SCHEDULED, null, null);
		Meeting blank = meeting(team, TOMORROW.plusSeconds(7200), MeetingStatus.SCHEDULED, "", null);

		service(NOW).createMissingLinks();

		assertThat(linkOf(meeting)).isEqualTo(LINK);
		assertThat(linkOf(blank)).isEqualTo(LINK);
		verify(google, times(2)).createMeeting();
	}

	@Test
	void leavesPastCancelledInPersonPlacedJustMadeAndLinkedMeetingsAlone() {
		meeting(team, NOW.minusSeconds(60), MeetingStatus.SCHEDULED, null, null);
		meeting(team, TOMORROW, MeetingStatus.CANCELLED, null, null);
		meeting(team, TOMORROW.plusSeconds(3600), MeetingStatus.SCHEDULED, null, request(MeetingMode.IN_PERSON));
		Meeting own = meeting(team, TOMORROW.plusSeconds(7200), MeetingStatus.SCHEDULED,
				"https://meet.google.com/own-link-abc", null);
		Meeting fresh = meeting(team, TOMORROW.plusSeconds(9000), MeetingStatus.SCHEDULED, null, null);
		made(fresh, NOW.minusSeconds(20));
		Meeting placed = meeting(team, TOMORROW.plusSeconds(10800), MeetingStatus.SCHEDULED, null, null);
		placed.setPlace("Kütüphane, 2. kat");
		meetingRepository.saveAndFlush(placed);

		service(NOW).createMissingLinks();

		verify(google, never()).createMeeting();
		assertThat(linkOf(own)).isEqualTo("https://meet.google.com/own-link-abc");
	}

	@Test
	void anOnlineOrUndecidedRequestGetsALink() {
		Meeting online = meeting(team, TOMORROW, MeetingStatus.SCHEDULED, null, request(MeetingMode.ONLINE));
		Meeting undecided = meeting(team, TOMORROW.plusSeconds(3600), MeetingStatus.SCHEDULED, null,
				request(MeetingMode.NO_PREFERENCE));

		service(NOW).createMissingLinks();

		assertThat(linkOf(online)).isEqualTo(LINK);
		assertThat(linkOf(undecided)).isEqualTo(LINK);
	}

	@Test
	void teamsInOneGroupSessionShareOneLink() {
		Meeting first = meeting(team, TOMORROW, MeetingStatus.SCHEDULED, null, null);
		Meeting second = meeting(otherTeam, TOMORROW, MeetingStatus.SCHEDULED, null, null);

		service(NOW).createMissingLinks();

		assertThat(linkOf(first)).isEqualTo(LINK);
		assertThat(linkOf(second)).isEqualTo(LINK);
		verify(google, times(1)).createMeeting();
	}

	@Test
	void aSeatAddedToASessionThatHasALinkGetsThatLink() {
		meeting(team, TOMORROW, MeetingStatus.SCHEDULED, "https://meet.google.com/own-link-abc", null);
		Meeting added = meeting(otherTeam, TOMORROW, MeetingStatus.SCHEDULED, null, null);

		service(NOW).createMissingLinks();

		assertThat(linkOf(added)).isEqualTo("https://meet.google.com/own-link-abc");
		verify(google, never()).createMeeting();
	}

	@Test
	void aLinkEnteredMeanwhileIsNotReplaced() {
		Meeting meeting = meeting(team, TOMORROW, MeetingStatus.SCHEDULED, null, null);
		when(google.createMeeting()).thenAnswer(call -> {
			entityManager.createNativeQuery("update meeting set meet_link = 'https://zoom.us/j/1' where id = ?1")
					.setParameter(1, meeting.getId())
					.executeUpdate();
			return LINK;
		});

		service(NOW).createMissingLinks();

		assertThat(linkOf(meeting)).isEqualTo("https://zoom.us/j/1");
	}

	@Test
	void afterARefusalGoogleIsLeftAloneForAWhileAndThenAskedAgain() {
		Meeting meeting = meeting(team, TOMORROW, MeetingStatus.SCHEDULED, null, null);
		Clock clock = mock(Clock.class);
		when(clock.instant()).thenReturn(NOW, NOW.plusSeconds(60), NOW.plus(Duration.ofMinutes(10)));
		when(google.createMeeting()).thenThrow(new IllegalStateException("refused")).thenReturn(LINK);
		MeetLinkService service = new MeetLinkService(meetingRepository, google, clock);

		service.createMissingLinks();
		service.createMissingLinks();
		verify(google, times(1)).createMeeting();
		service.createMissingLinks();

		assertThat(linkOf(meeting)).isEqualTo(LINK);
	}

	@Test
	void theSchedulerExistsOnlyWhereItIsTurnedOn() {
		ApplicationContextRunner runner = new ApplicationContextRunner()
				.withBean(MeetLinkService.class, () -> mock(MeetLinkService.class))
				.withUserConfiguration(MeetLinkScheduler.class);

		runner.run(context -> assertThat(context).doesNotHaveBean(MeetLinkScheduler.class));
		runner.withPropertyValues("app.google-meet.enabled=true").run(context -> {
			context.getBean(MeetLinkScheduler.class).createMissingLinks();
			verify(context.getBean(MeetLinkService.class), timeout(5000)).createMissingLinks();
		});
	}

	@Test
	void theSchedulerHandsTheRunToItsOwnThreadAndSkipsATickWhileOneIsGoing() throws Exception {
		MeetLinkService slow = mock(MeetLinkService.class);
		CountDownLatch started = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		String[] ranOn = new String[1];
		doAnswer(call -> {
			ranOn[0] = Thread.currentThread().getName();
			started.countDown();
			release.await(5, TimeUnit.SECONDS);
			return null;
		}).when(slow).createMissingLinks();
		MeetLinkScheduler scheduler = new MeetLinkScheduler(slow);

		scheduler.createMissingLinks();
		assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
		// The pool's thread is back at once, and a tick during the run does not start a second one.
		scheduler.createMissingLinks();
		release.countDown();

		verify(slow, timeout(5000).times(1)).createMissingLinks();
		assertThat(ranOn[0]).isEqualTo("meet-link");
		scheduler.stop();
	}

	@Test
	void aFailedRunDoesNotStopTheNextTick() throws Exception {
		MeetLinkService failing = mock(MeetLinkService.class);
		doThrow(new IllegalStateException("database away")).doNothing().when(failing).createMissingLinks();
		MeetLinkScheduler scheduler = new MeetLinkScheduler(failing);

		scheduler.createMissingLinks();
		// Ticks until one starts after the failed run let go.
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (mockingDetails(failing).getInvocations().size() < 2 && System.nanoTime() < deadline) {
			scheduler.createMissingLinks();
			Thread.sleep(10);
		}

		verify(failing, atLeast(2)).createMissingLinks();
		scheduler.stop();
	}

	@Test
	void aGuestCopyTakesItsOriginalsLinkInsteadOfASecondRoom() {
		Meeting original = meeting(team, TOMORROW, MeetingStatus.SCHEDULED, null, null);
		Meeting copy = meetingRepository.saveAndFlush(original.copyFor(otherTeam, user("Kerem Su", UserRole.MENTOR)));
		made(copy, NOW.minus(Duration.ofHours(1)));

		service(NOW).createMissingLinks();

		assertThat(linkOf(original)).isEqualTo(LINK);
		assertThat(linkOf(copy)).isEqualTo(LINK);
		verify(google, times(1)).createMeeting();
	}

	@Test
	void anOriginalLinkedAfterItsCopyTakesTheCopysLink() {
		// The original is still in its grace minute, so the copy is linked first, as when the two fall into
		// different batches.
		Meeting original = meeting(team, TOMORROW, MeetingStatus.SCHEDULED, null, null);
		Meeting copy = meetingRepository.saveAndFlush(original.copyFor(otherTeam, user("Kerem Su", UserRole.MENTOR)));
		made(copy, NOW.minus(Duration.ofHours(1)));
		made(original, NOW);

		service(NOW).createMissingLinks();
		assertThat(linkOf(copy)).isEqualTo(LINK);
		assertThat(linkOf(original)).isNull();

		service(NOW.plus(Duration.ofMinutes(2))).createMissingLinks();

		assertThat(linkOf(original)).isEqualTo(LINK);
		verify(google, times(1)).createMeeting();
	}

	@Test
	void aGuestCopyTakesALinkTheMentorEnteredOnTheOriginalAfterTheInvite() {
		Meeting original = meeting(team, TOMORROW, MeetingStatus.SCHEDULED, null, null);
		Meeting copy = meetingRepository.saveAndFlush(original.copyFor(otherTeam, user("Kerem Su", UserRole.MENTOR)));
		made(copy, NOW.minus(Duration.ofHours(1)));
		original.setMeetLink("https://meet.google.com/own-link");
		meetingRepository.saveAndFlush(original);

		service(NOW).createMissingLinks();

		assertThat(linkOf(copy)).isEqualTo("https://meet.google.com/own-link");
		verify(google, never()).createMeeting();
	}

	@Test
	void aGuestCopyOfAMeetingMovedToAnotherTimeGetsALinkOfItsOwn() {
		Meeting original = meeting(team, TOMORROW, MeetingStatus.SCHEDULED, null, null);
		Meeting copy = meetingRepository.saveAndFlush(original.copyFor(otherTeam, user("Kerem Su", UserRole.MENTOR)));
		made(copy, NOW.minus(Duration.ofHours(1)));
		original.setScheduledAt(TOMORROW.plus(Duration.ofHours(2)));
		original.setMeetLink("https://meet.google.com/moved");
		meetingRepository.saveAndFlush(original);

		service(NOW).createMissingLinks();

		assertThat(linkOf(copy)).isEqualTo(LINK);
		verify(google, times(1)).createMeeting();
	}

	@Test
	void aGuestCopyOfAFaceToFaceMeetingGetsNoLink() {
		Meeting original = meeting(team, TOMORROW, MeetingStatus.SCHEDULED, null, request(MeetingMode.IN_PERSON));
		Meeting copy = meetingRepository.saveAndFlush(original.copyFor(otherTeam, user("Kerem Su", UserRole.MENTOR)));
		made(copy, NOW.minus(Duration.ofHours(1)));

		service(NOW).createMissingLinks();

		assertThat(linkOf(copy)).isNull();
		verify(google, never()).createMeeting();
	}

	@Test
	void aGuestCopyOfACancelledMeetingGetsALinkOfItsOwn() {
		Meeting original = meeting(team, TOMORROW, MeetingStatus.SCHEDULED, null, null);
		Meeting copy = meetingRepository.saveAndFlush(original.copyFor(otherTeam, user("Kerem Su", UserRole.MENTOR)));
		made(copy, NOW.minus(Duration.ofHours(1)));
		original.setStatus(MeetingStatus.CANCELLED);
		meetingRepository.saveAndFlush(original);

		service(NOW).createMissingLinks();

		assertThat(linkOf(copy)).isEqualTo(LINK);
		assertThat(linkOf(original)).isNull();

		// Removing the original keeps the copy as a meeting of its own.
		meetingRepository.deleteById(original.getId());
		meetingRepository.flush();
		entityManager.clear();
		assertThat(meetingRepository.findById(copy.getId()).orElseThrow().getCopyOf()).isNull();
	}

	private MeetLinkService service(Instant now) {
		return new MeetLinkService(meetingRepository, google, Clock.fixed(now, ZoneOffset.UTC));
	}

	private String linkOf(Meeting meeting) {
		entityManager.clear();
		return meetingRepository.findById(meeting.getId()).orElseThrow().getMeetLink();
	}

	private Meeting meeting(Organization of, Instant at, MeetingStatus status, String link,
			MentorshipRequest request) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(of);
		meeting.setMentor(mentor);
		meeting.setMentorshipRequest(request);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(45);
		meeting.setStatus(status);
		meeting.setMeetLink(link);
		Meeting saved = meetingRepository.saveAndFlush(meeting);
		made(saved, NOW.minus(Duration.ofHours(1)));
		return saved;
	}

	private void made(Meeting meeting, Instant at) {
		entityManager.createNativeQuery("update meeting set created_at = ?1 where id = ?2")
				.setParameter(1, Timestamp.from(at))
				.setParameter(2, meeting.getId())
				.executeUpdate();
	}

	private MentorshipRequest request(MeetingMode mode) {
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(user("Deniz Ak", UserRole.MENTEE));
		request.setOrganization(team);
		request.setMentor(mentor);
		request.setRequestedForName("Döngü");
		request.setSupportArea("Finans");
		request.setSummary("Finans");
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(mode);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		return requestRepository.saveAndFlush(request);
	}

	private AppUser user(String name, UserRole role) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@meetlink.test");
		user.setRole(role);
		return userRepository.saveAndFlush(user);
	}

	private Organization organization(String name) {
		Organization organization = new Organization();
		organization.setName(name);
		return organizationRepository.saveAndFlush(organization);
	}
}
