package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.dps.teknokent.domain.InstitutionDataSource;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.AcceptProposedSlotRequest;
import com.dps.teknokent.dto.requests.CreateMeetingRequest;
import com.dps.teknokent.dto.requests.CreatePeerHandMatchRequest;
import com.dps.teknokent.dto.requests.CreatePeerMentoringRequest;
import com.dps.teknokent.dto.requests.DecideMentorshipRequest;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.InstitutionPerson;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramPeerCategory;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.InstitutionPersonRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramPeerCategoryRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.service.CoordinatorPeerHandMatchService;
import com.dps.teknokent.service.MeetingService;
import com.dps.teknokent.service.MentorshipRequestService;
import com.dps.teknokent.service.PeerMentoringService;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.ProposedSlots;

/**
 * A peer mentor with one place: whoever takes it, every other way in is refused and a waiting request stays as it was.
 * Its own context and database (the extra properties), because these transactions really commit.
 */
@SpringBootTest(properties = { "app.edition=ODTU", "test.context=full-peer-mentor",
		"spring.datasource.url=jdbc:h2:mem:full-peer-mentor-${random.uuid};MODE=PostgreSQL;DATABASE_TO_LOWER=true;"
				+ "DEFAULT_NULL_ORDERING=HIGH;LOCK_TIMEOUT=20000" })
class FullPeerMentorIntegrationTest {

	private static final String FULL = "Bu akran mentorunun kontenjanı dolu.";
	private static final String NO_PLACE_LEFT = "Mentee kontenjanınız dolu.";

	@Autowired
	private PeerMentoringService peerMentoring;
	@Autowired
	private MentorshipRequestService mentorshipRequests;
	@Autowired
	private MeetingService meetings;
	@Autowired
	private CoordinatorPeerHandMatchService handMatches;
	@Autowired
	private AppUserRepository users;
	@Autowired
	private InstitutionPersonRepository people;
	@Autowired
	private ProgramRepository programs;
	@Autowired
	private ProgramMentorRepository programMentors;
	@Autowired
	private ProgramPeerCategoryRepository categories;
	@Autowired
	private MentorProfileRepository profiles;
	@Autowired
	private MentorAvailabilitySlotRepository slots;
	@Autowired
	private MentorshipRequestRepository requests;

	private final Instant day = Instant.now().truncatedTo(ChronoUnit.HOURS).plus(Duration.ofDays(3));
	private int slotsMade;
	private AppUser admin;
	private Program program;
	private AppUser mentor;

	@BeforeEach
	void setUp() {
		admin = user(UserRole.ADMIN);
		program = peerProgram();
		mentor = peerMentorWithOnePlace();
	}

	@Test
	void aNewRequestToAFullMentorIsRefused() {
		accept(ask(student()));
		AppUser late = student();

		refused(() -> ask(late), FULL);
		assertThat(requests.findByRequesterIdOrderByCreatedAtDesc(late.getId())).isEmpty();
	}

	@Test
	void anAcceptAfterTheLastPlaceWentIsRefusedAndTheRequestWaitsUntilAPlaceIsFree() {
		UUID first = ask(student());
		UUID second = ask(student());
		accept(first);

		refused(() -> accept(second), NO_PLACE_LEFT);
		assertThat(statusOf(second)).isEqualTo(MentorshipRequestStatus.PENDING);

		MentorProfile profile = profiles.findById(mentor.getId()).orElseThrow();
		profile.setMenteeCapacity(2);
		profiles.saveAndFlush(profile);
		accept(second);
		assertThat(statusOf(second)).isEqualTo(MentorshipRequestStatus.ACCEPTED);
	}

	@Test
	void aFullMentorMayStillDecline() {
		UUID first = ask(student());
		UUID second = ask(student());
		accept(first);

		decide(second, MentorshipRequestStatus.DECLINED, "Kontenjanım doldu.");
		assertThat(statusOf(second)).isEqualTo(MentorshipRequestStatus.DECLINED);
	}

	@Test
	void aStudentPickingAProposedTimeAfterTheLastPlaceWentIsRefused() {
		UUID first = ask(student());
		AppUser student = student();
		UUID second = ask(student);
		String time = MeetingSlotTimes.formatMachineSlot(day.plus(Duration.ofDays(20)));
		decide(second, MentorshipRequestStatus.COUNTER_PROPOSED, ProposedSlots.LINE_PREFIX + time);
		accept(first);

		refused(() -> mentorshipRequests.acceptProposedSlot(second,
				new AcceptProposedSlotRequest(student.getId(), time)), FULL);
		assertThat(statusOf(second)).isEqualTo(MentorshipRequestStatus.COUNTER_PROPOSED);
	}

	/** A meeting the mentor plans on a waiting request accepts it. */
	@Test
	void aCalendarMeetingOnAWaitingRequestIsRefusedToo() {
		UUID first = ask(student());
		UUID second = ask(student());
		accept(first);

		refused(() -> meetings.create(mentor.getId(), new CreateMeetingRequest(null, mentor.getId(),
				day.plus(Duration.ofDays(20)), 45, "Görüşme", null, null, null, MeetingStatus.SCHEDULED, false,
				List.of(), null, second)), NO_PLACE_LEFT);
		assertThat(statusOf(second)).isEqualTo(MentorshipRequestStatus.PENDING);
	}

	@Test
	void twoAcceptsAtTheSameMomentGiveTheLastPlaceOnce() throws Exception {
		UUID first = ask(student());
		UUID second = ask(student());

		assertThat(atOnce(() -> accept(first), () -> accept(second))).isEqualTo(1);
		assertThat(Stream.of(first, second).map(this::statusOf))
				.containsExactlyInAnyOrder(MentorshipRequestStatus.ACCEPTED, MentorshipRequestStatus.PENDING);
	}

	@Test
	void aCoordinatorsMatchAndAnAcceptAtTheSameMomentGiveTheLastPlaceOnce() throws Exception {
		UUID waiting = ask(student());
		AppUser matched = student();
		UUID slot = slot();

		assertThat(atOnce(() -> accept(waiting), () -> handMatches.match(admin.getId(),
				new CreatePeerHandMatchRequest(null, program.getId(), matched.getId(), mentor.getId(),
						PeerTopicCategory.CAREER_INTERNSHIP, slot, null, false))))
				.isEqualTo(1);
	}

	/** Runs both together, each in its own transaction, and says how many were not refused with a 409. */
	private static int atOnce(Callable<?> one, Callable<?> other) throws Exception {
		CountDownLatch start = new CountDownLatch(1);
		int done = 0;
		try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
			List<Future<Object>> runs = Stream.of(one, other).map(run -> pool.submit(() -> {
				start.await();
				return (Object) run.call();
			})).toList();
			start.countDown();
			for (Future<Object> run : runs) {
				try {
					run.get(30, TimeUnit.SECONDS);
					done++;
				} catch (ExecutionException refused) {
					assertThat(refused).hasCauseInstanceOf(ConflictException.class);
				}
			}
		}
		return done;
	}

	private static void refused(ThrowingCallable action, String message) {
		assertThatThrownBy(action).isInstanceOf(ConflictException.class).hasMessageStartingWith(message);
	}

	private UUID ask(AppUser student) {
		return peerMentoring.create(student.getId(), new CreatePeerMentoringRequest(null, mentor.getId(),
				PeerTopicCategory.CAREER_INTERNSHIP, "Staj başvurularımı birlikte gözden geçirebilir miyiz?", slot(),
				PeerMeetingFormat.ONLINE)).id();
	}

	private UUID accept(UUID requestId) {
		return decide(requestId, MentorshipRequestStatus.ACCEPTED, "Görüşelim.");
	}

	private UUID decide(UUID requestId, MentorshipRequestStatus status, String message) {
		return mentorshipRequests.decide(requestId,
				new DecideMentorshipRequest(mentor.getId(), status, message, List.of())).id();
	}

	private MentorshipRequestStatus statusOf(UUID requestId) {
		return requests.findStatusById(requestId).orElseThrow();
	}

	/** A free time of the mentor's, each on its own day. */
	private UUID slot() {
		MentorAvailabilitySlot slot = new MentorAvailabilitySlot();
		slot.setMentor(mentor);
		slot.setStartsAt(day.plus(Duration.ofDays(slotsMade++)));
		slot.setDurationMinutes(45);
		return slots.saveAndFlush(slot).getId();
	}

	private AppUser student() {
		AppUser student = user(UserRole.MENTEE);
		InstitutionPerson person = new InstitutionPerson("METU", UUID.randomUUID().toString());
		person.setUser(student);
		person.setStudent(true);
		person.setFullName(student.getFullName());
		person.setDepartmentName("Bilgisayar Mühendisliği");
		person.setSource(InstitutionDataSource.IMPORT);
		person.setSyncedAt(Instant.now());
		people.saveAndFlush(person);
		return student;
	}

	private AppUser peerMentorWithOnePlace() {
		AppUser user = student();
		user.grant(UserRole.MENTOR, PermissionSource.BADGE, Instant.now());
		user = users.saveAndFlush(user);
		MentorProfile profile = MentorProfile.blankFor(user, 0);
		profile.getSpecialties().add(PeerTopicCategory.CAREER_INTERNSHIP.name());
		profile.setMenteeCapacity(1);
		profiles.saveAndFlush(profile);
		ProgramMentor membership = new ProgramMentor();
		membership.setId(UUID.randomUUID());
		membership.setProgramId(program.getId());
		membership.setMentorId(user.getId());
		membership.setStatus(ProgramMentorStatus.ACCEPTED);
		membership.setInvitedBy(ProgramMentorInvitedBy.MENTOR);
		membership.setCreatedAt(Instant.now());
		programMentors.saveAndFlush(membership);
		return user;
	}

	private AppUser user(UserRole role) {
		AppUser user = new AppUser();
		user.setFullName("Deneme " + role.name());
		user.setEmail(UUID.randomUUID() + "@full-mentor.test");
		user.setRole(role);
		user.setProgramId(role == UserRole.MENTEE ? program.getId() : null);
		return users.saveAndFlush(user);
	}

	private Program peerProgram() {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName("Akran Mentörlüğü");
		created.setCreatedBy(admin.getId());
		created.setCreatedAt(Instant.now());
		created.setStatus(ProgramStatus.ACTIVE);
		created.setProgramType(ProgramType.PEER_MENTORING);
		created = programs.saveAndFlush(created);
		categories.saveAndFlush(new ProgramPeerCategory(created.getId(), PeerTopicCategory.CAREER_INTERNSHIP,
				admin.getId(), Instant.now()));
		return created;
	}
}
