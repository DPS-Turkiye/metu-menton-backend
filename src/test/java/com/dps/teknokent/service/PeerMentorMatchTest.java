package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.IdentityKind;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.PeerTopicLevel;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.dto.responses.PeerCategoryCountResponse;
import com.dps.teknokent.dto.responses.PeerMentorMatchResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.InstitutionPerson;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.InstitutionPersonRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorCount;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.PeerMentorDraftRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;

/** "Bana uygun mentoru bul": who is offered for a topic, and in which order. */
class PeerMentorMatchTest {

	private static final UUID PROGRAM_ID = UUID.randomUUID();
	private static final PeerTopicCategory CAREER = PeerTopicCategory.CAREER_INTERNSHIP;

	private final DomainLookupService lookup = mock(DomainLookupService.class);
	private final InstitutionDirectoryService directory = mock(InstitutionDirectoryService.class);
	private final InstitutionPersonRepository people = mock(InstitutionPersonRepository.class);
	private final MenteeProgramService programs = mock(MenteeProgramService.class);
	private final MentorProfileService profiles = mock(MentorProfileService.class);
	private final MentorshipRequestRepository requests = mock(MentorshipRequestRepository.class);
	private final MentorProfileRepository profileRepository = mock(MentorProfileRepository.class);
	private final ProgramPeerCategoryService peerCategories = mock(ProgramPeerCategoryService.class);
	private final MentorSlotHolds holds = mock(MentorSlotHolds.class);
	private final PeerMentoringService service = new PeerMentoringService(lookup, directory, people, programs, profiles,
			mock(MentorshipRequestService.class), requests, mock(PersonalTeamService.class), profileRepository,
			mock(AppUserRepository.class), mock(BadgeService.class), peerCategories,
			mock(ProgramMentorRepository.class), mock(ProgramRepository.class),
			mock(MentorAvailabilitySlotRepository.class),
			mock(PeerMentorDraftRepository.class), holds);

	private final List<MentorProfileResponse> everyone = new ArrayList<>();
	private final Set<UUID> inProgram = new HashSet<>();
	private final Map<UUID, MentorProfile> published = new HashMap<>();
	private final Set<UUID> free = new HashSet<>();
	private final Set<UUID> paused = new HashSet<>();
	private final Map<UUID, Long> waiting = new HashMap<>();
	private AppUser student;

	@BeforeEach
	void setUp() {
		student = user("Ayşe Yılmaz", Set.of(IdentityKind.STUDENT), UserRole.MENTEE);
		department(student.getId(), "Psikoloji");
		when(programs.programOf(student)).thenReturn(Optional.of(PROGRAM_ID));
		when(programs.acceptedMentorIds(PROGRAM_ID)).thenReturn(inProgram);
		when(peerCategories.activeIn(PROGRAM_ID)).thenReturn(EnumSet.allOf(PeerTopicCategory.class));
		when(profiles.findAmongExcept(any(), eq(student.getId()))).thenAnswer(invocation -> {
			Set<UUID> among = invocation.getArgument(0);
			return everyone.stream()
					.filter(profile -> among.contains(profile.id()) && !profile.id().equals(student.getId()))
					.toList();
		});
		when(profileRepository.findAllById(any())).thenAnswer(invocation -> {
			Collection<UUID> ids = invocation.getArgument(0);
			return ids.stream().map(published::get).toList();
		});
		when(profileRepository.findIdsNotAcceptingRequests(any())).thenReturn(paused);
		when(holds.withFreeSlotBetween(any(), any(), any())).thenAnswer(invocation -> Set.copyOf(free));
		when(requests.countByMentorIdInAndStatusIn(any(), any())).thenAnswer(invocation -> waiting.entrySet().stream()
				.map(entry -> count(entry.getKey(), entry.getValue()))
				.toList());
	}

	@Test
	void theMentorWithMostOfTheAskedSubTopicsComesFirstEvenBeforeABetterLevelADepartmentAndAFreeHour() {
		AppUser generalist = mentor("Genel Mentor", List.of(CAREER), List.of(), PeerTopicLevel.ADVANCED);
		department(generalist.getId(), "Psikoloji");
		free.add(generalist.getId());
		AppUser one = mentor("Tek Konu", List.of(CAREER), List.of("cv"), null);
		AppUser both = mentor("İki Konu", List.of(CAREER), List.of("interview", "CV ", "excel"), null);

		PeerMentorMatchResponse match = service.match(student.getId(), CAREER, List.of("cv", "interview"), true);

		assertThat(names(match)).containsExactly(both.getFullName(), one.getFullName(), generalist.getFullName());
		assertThat(match.mentors()).extracting(PeerMentorMatchResponse.Match::subTopics)
				.containsExactly(List.of("cv", "interview"), List.of("cv"), List.of());
		assertThat(match.total()).isEqualTo(3);
	}

	@Test
	void aFreeHourThisWeekComesBeforeTheLevelOnlyForAStudentInAHurry() {
		AppUser advanced = mentor("İleri", List.of(CAREER), List.of(), PeerTopicLevel.ADVANCED);
		AppUser available = mentor("Müsait", List.of(CAREER), List.of(), PeerTopicLevel.BASIC);
		free.add(available.getId());

		assertThat(names(service.match(student.getId(), CAREER, List.of(), true)))
				.containsExactly(available.getFullName(), advanced.getFullName());
		assertThat(names(service.match(student.getId(), CAREER, List.of(), false)))
				.containsExactly(advanced.getFullName(), available.getFullName());
	}

	@Test
	void levelsRankFromAdvancedToBasicWithNoLevelLast() {
		AppUser none = mentor("Seviyesiz", List.of(CAREER), List.of(), null);
		AppUser basic = mentor("Temel", List.of(CAREER), List.of(), PeerTopicLevel.BASIC);
		AppUser advanced = mentor("İleri", List.of(CAREER), List.of(), PeerTopicLevel.ADVANCED);
		AppUser intermediate = mentor("Orta", List.of(CAREER), List.of(), PeerTopicLevel.INTERMEDIATE);

		PeerMentorMatchResponse match = service.match(student.getId(), CAREER, List.of(), false);

		assertThat(names(match)).containsExactly(advanced.getFullName(), intermediate.getFullName(),
				basic.getFullName(), none.getFullName());
		assertThat(match.mentors()).extracting(PeerMentorMatchResponse.Match::level)
				.containsExactly(PeerTopicLevel.ADVANCED, PeerTopicLevel.INTERMEDIATE, PeerTopicLevel.BASIC, null);
	}

	@Test
	void aLevelInAnotherTopicDoesNotCount() {
		AppUser here = mentor("Burada", List.of(CAREER), List.of(), PeerTopicLevel.BASIC);
		AppUser elsewhere = mentor("Başka Konuda", List.of(CAREER, PeerTopicCategory.INTERNATIONAL), List.of(), null);
		published.get(elsewhere.getId()).getCategoryLevels().put(PeerTopicCategory.INTERNATIONAL,
				PeerTopicLevel.ADVANCED);

		assertThat(names(service.match(student.getId(), CAREER, List.of(), false)))
				.containsExactly(here.getFullName(), elsewhere.getFullName());
	}

	@Test
	void theSameDepartmentThenTheFewestMenteesAndWaitingRequestsBreakTies() {
		AppUser twoMentees = mentor("İki Mentee", List.of(CAREER), List.of(), null, 5, 2);
		AppUser menteeAndWaiting = mentor("Bir Mentee İki Bekleyen", List.of(CAREER), List.of(), null, 5, 1);
		waiting.put(menteeAndWaiting.getId(), 2L);
		AppUser idle = mentor("Boş", List.of(CAREER), List.of(), null, 5, 0);
		AppUser neighbour = mentor("Aynı Bölüm", List.of(CAREER), List.of(), null, 5, 4);
		department(neighbour.getId(), "Psikoloji");

		PeerMentorMatchResponse match = service.match(student.getId(), CAREER, List.of(), false);

		assertThat(names(match)).containsExactly(neighbour.getFullName(), idle.getFullName(),
				twoMentees.getFullName(), menteeAndWaiting.getFullName());
		assertThat(match.mentors().getFirst().mentor().recommendationReasons()).hasSize(1);
		assertThat(match.mentors().get(1).mentor().recommendationReasons()).isEmpty();
	}

	@Test
	void aFullTieKeepsOneOrderWhateverOrderTheMentorsAreReadIn() {
		for (int index = 0; index < 4; index++) {
			mentor("Mentor " + index, List.of(CAREER), List.of("cv"), PeerTopicLevel.BASIC);
		}
		List<String> first = names(service.match(student.getId(), CAREER, List.of("cv"), false));

		Collections.reverse(everyone);

		assertThat(names(service.match(student.getId(), CAREER, List.of("cv"), false))).isEqualTo(first);
	}

	@Test
	void fullPausedAskedAndCurrentMentorsAreNotOfferedButOnesWhoDeclinedOrWhoseMentoringEndedAre() {
		mentor("Dolu", List.of(CAREER), List.of("cv"), PeerTopicLevel.ADVANCED, 2, 2);
		paused.add(mentor("Ara Verdi", List.of(CAREER), List.of("cv"), PeerTopicLevel.ADVANCED).getId());
		List<MentorshipRequest> sent = new ArrayList<>();
		for (MentorshipRequestStatus status : MentorshipRequestStatus.values()) {
			sent.add(request(mentor(status.name(), List.of(CAREER), List.of(), null), status));
		}
		when(requests.findByRequesterIdOrderByCreatedAtDesc(student.getId())).thenReturn(sent);

		PeerMentorMatchResponse match = service.match(student.getId(), CAREER, List.of("cv"), false);

		// An ended mentoring may be asked for again.
		assertThat(names(match)).containsExactlyInAnyOrder(MentorshipRequestStatus.DECLINED.name(),
				MentorshipRequestStatus.WITHDRAWN.name(), MentorshipRequestStatus.CANCELLED.name());
		assertThat(match.mentors()).allSatisfy(found -> {
			assertThat(found.mentor().capacityFull()).isFalse();
			assertThat(found.mentor().acceptingRequests()).isTrue();
		});
	}

	@Test
	void mentorsOfAnotherProgramAndTheStudentThemselvesAreNeverReturned() {
		AppUser other = mentor("Başka Program", List.of(CAREER), List.of("cv"), PeerTopicLevel.ADVANCED);
		inProgram.remove(other.getId());
		AppUser teknokent = user("Teknokent Mentoru", Set.of(), UserRole.MENTOR);
		publish(teknokent, List.of(CAREER), List.of("cv"), null, null, 0);
		publish(student, List.of(CAREER), List.of("cv"), null, null, 0);
		AppUser own = mentor("Kendi Program", List.of(CAREER), List.of(), null);

		PeerMentorMatchResponse match = service.match(student.getId(), CAREER, List.of("cv"), false);

		assertThat(names(match)).containsExactly(own.getFullName());
		assertThat(match.total()).isEqualTo(1);
	}

	@Test
	void aShortListIsNeverFilledUpWithOtherTopicsWhichAreCountedInstead() {
		AppUser only = mentor("Tek Mentor", List.of(PeerTopicCategory.TECHNICAL_DIGITAL), List.of(), null);
		mentor("Kampüs", List.of(PeerTopicCategory.CAMPUS_LIFE), List.of("excel"), PeerTopicLevel.ADVANCED);
		mentor("Kampüs ve Kariyer", List.of(CAREER, PeerTopicCategory.CAMPUS_LIFE), List.of(), null);
		mentor("Dolu", List.of(PeerTopicCategory.INTERNATIONAL), List.of(), null, 1, 1);

		PeerMentorMatchResponse match = service.match(student.getId(), PeerTopicCategory.TECHNICAL_DIGITAL,
				List.of("excel"), false);

		assertThat(names(match)).containsExactly(only.getFullName());
		assertThat(match.otherTopics()).containsExactly(new PeerCategoryCountResponse(CAREER, 1),
				new PeerCategoryCountResponse(PeerTopicCategory.CAMPUS_LIFE, 2));
	}

	@Test
	void noMatchIsAnEmptyListWithTheTopicsThatHaveMentors() {
		mentor("Kampüs", List.of(PeerTopicCategory.CAMPUS_LIFE), List.of(), null);

		PeerMentorMatchResponse match = service.match(student.getId(), CAREER, List.of("cv"), true);

		assertThat(match.total()).isZero();
		assertThat(match.mentors()).isEmpty();
		assertThat(match.otherTopics())
				.containsExactly(new PeerCategoryCountResponse(PeerTopicCategory.CAMPUS_LIFE, 1));
	}

	@Test
	void aTopicTheProgramDoesNotUseMatchesNobodyAndIsNotOffered() {
		mentor("Kariyer", List.of(CAREER, PeerTopicCategory.CAMPUS_LIFE), List.of(), null);
		when(peerCategories.activeIn(PROGRAM_ID)).thenReturn(EnumSet.of(PeerTopicCategory.CAMPUS_LIFE));

		PeerMentorMatchResponse match = service.match(student.getId(), CAREER, List.of(), false);

		assertThat(match.mentors()).isEmpty();
		assertThat(match.otherTopics())
				.containsExactly(new PeerCategoryCountResponse(PeerTopicCategory.CAMPUS_LIFE, 1));
	}

	@Test
	void atMostFiveAreReturnedWithHowManyThereAreInAll() {
		for (int index = 0; index < 7; index++) {
			mentor("Mentor " + index, List.of(CAREER), List.of(), null);
		}

		PeerMentorMatchResponse match = service.match(student.getId(), CAREER, List.of(), false);

		assertThat(match.mentors()).hasSize(5);
		assertThat(match.total()).isEqualTo(7);
	}

	@Test
	void aStudentInNoProgramAndAnyoneWhoIsNotAnOdtuStudentGetNobody() {
		mentor("Kariyer", List.of(CAREER), List.of(), null);
		when(programs.programOf(student)).thenReturn(Optional.empty());
		PeerMentorMatchResponse match = service.match(student.getId(), CAREER, List.of(), false);
		assertThat(match.mentors()).isEmpty();
		assertThat(match.otherTopics()).isEmpty();

		AppUser founder = user("Kurucu", Set.of(), UserRole.MENTEE);
		assertThatThrownBy(() -> service.match(founder.getId(), CAREER, List.of(), false))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
	}

	private static List<String> names(PeerMentorMatchResponse match) {
		return match.mentors().stream().map(found -> found.mentor().fullName()).toList();
	}

	private AppUser mentor(String name, List<PeerTopicCategory> categories, List<String> subTopics,
			@Nullable PeerTopicLevel level) {
		return mentor(name, categories, subTopics, level, null, 0);
	}

	/** A peer mentor of the student's program, from another department until a test says otherwise. */
	private AppUser mentor(String name, List<PeerTopicCategory> categories, List<String> subTopics,
			@Nullable PeerTopicLevel level, @Nullable Integer capacity, long mentees) {
		AppUser mentor = user(name, Set.of(IdentityKind.STUDENT), UserRole.MENTEE, UserRole.MENTOR);
		publish(mentor, categories, subTopics, level, capacity, mentees);
		return mentor;
	}

	private void publish(AppUser mentor, List<PeerTopicCategory> categories, List<String> subTopics,
			@Nullable PeerTopicLevel level, @Nullable Integer capacity, long mentees) {
		inProgram.add(mentor.getId());
		if (!mentor.equals(student)) {
			department(mentor.getId(), "Fizik");
		}
		MentorProfile row = MentorProfile.blankFor(mentor, 1);
		row.setId(mentor.getId());
		if (level != null) {
			row.getCategoryLevels().put(categories.getFirst(), level);
		}
		published.put(mentor.getId(), row);
		everyone.add(new MentorProfileResponse(mentor.getId(), mentor.getFullName(), mentor.getEmail(), "ZD", "", "",
				"",
				"", "", "", "", "", "", "", "", categories.stream().map(Enum::name).toList(), List.of(), List.of(),
				capacity, "Yardımcı olabilirim.", 30, 0, null, null, List.of(), mentees, 0, List.of(), List.of(),
				List.of(), subTopics, null, List.of()));
	}

	private void department(UUID userId, String name) {
		InstitutionPerson person = new InstitutionPerson("odtu", UUID.randomUUID().toString());
		person.setDepartmentName(name);
		person.setClassYear(3);
		when(people.findFirstByUserIdOrderBySyncedAtDesc(userId)).thenReturn(Optional.of(person));
	}

	private AppUser user(String name, Set<IdentityKind> kinds, UserRole... roles) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		user.setEmail(user.getId() + "@odtu-dev.invalid");
		user.setPrimaryRole(roles[0]);
		for (UserRole role : roles) {
			user.grant(role, PermissionSource.ADMIN, Instant.now());
		}
		when(lookup.requireUser(user.getId())).thenReturn(user);
		when(directory.kindsOf(user.getId())).thenReturn(List.copyOf(kinds));
		return user;
	}

	private MentorshipRequest request(AppUser mentor, MentorshipRequestStatus status) {
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setRequester(student);
		request.setMentor(mentor);
		request.setSupportArea(CAREER.name());
		request.setStatus(status);
		return request;
	}

	private static MentorCount count(UUID mentorId, long total) {
		return new MentorCount() {

			@Override
			public UUID getMentorId() {
				return mentorId;
			}

			@Override
			public Long getTotal() {
				return total;
			}
		};
	}
}
