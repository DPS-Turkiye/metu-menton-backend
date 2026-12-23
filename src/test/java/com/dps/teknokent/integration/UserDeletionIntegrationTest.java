package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Field;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.CoordinatorWarningKind;
import com.dps.teknokent.domain.DocumentKind;
import com.dps.teknokent.domain.InstitutionDataSource;
import com.dps.teknokent.domain.IskurTeamRolePreference;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingProposalStatus;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorLanguage;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestMessageType;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.PeerActionOwner;
import com.dps.teknokent.domain.PeerActivityType;
import com.dps.teknokent.domain.PeerDocumentVisibility;
import com.dps.teknokent.domain.PeerEvidenceType;
import com.dps.teknokent.domain.PeerMeetingTopic;
import com.dps.teknokent.domain.PeerMentorSkill;
import com.dps.teknokent.domain.PeerReportStatus;
import com.dps.teknokent.domain.PeerSessionCancelCategory;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.PlatformFeedbackKind;
import com.dps.teknokent.domain.ProcessingConsentPurpose;
import com.dps.teknokent.domain.ProcessingConsentSource;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserDeletionCleanupKind;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.AppUserIdentity;
import com.dps.teknokent.entity.CoordinatorWarningHandled;
import com.dps.teknokent.entity.DataProcessingConsent;
import com.dps.teknokent.entity.InstitutionPerson;
import com.dps.teknokent.entity.IskurOnboarding;
import com.dps.teknokent.entity.IskurScheduleRange;
import com.dps.teknokent.entity.IskurTaskOutput;
import com.dps.teknokent.entity.IskurTeamAnnouncement;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingAssistantShare;
import com.dps.teknokent.entity.MeetingProposal;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.MentorshipRequestMessage;
import com.dps.teknokent.entity.MentorshipRequestRecommendationItem;
import com.dps.teknokent.entity.MentorshipRequestRecommendationRun;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.entity.OfficeHoursMailOutbox;
import com.dps.teknokent.entity.OnboardingDraft;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.PeerActivity;
import com.dps.teknokent.entity.PeerDailyReport;
import com.dps.teknokent.entity.PeerMeetingReport;
import com.dps.teknokent.entity.PeerMeetingReportAction;
import com.dps.teknokent.entity.PeerMentorDocument;
import com.dps.teknokent.entity.PeerWeeklyReport;
import com.dps.teknokent.entity.PlatformFeedback;
import com.dps.teknokent.entity.StoredDocument;
import com.dps.teknokent.entity.StudentInterest;
import com.dps.teknokent.entity.TeamMembership;
import com.dps.teknokent.entity.UserDeletionAudit;
import com.dps.teknokent.entity.UserDeletionCleanup;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.UserDeletionAuditRepository;
import com.dps.teknokent.repository.UserDeletionCleanupRepository;
import com.dps.teknokent.security.AppUserPrincipal;
import com.dps.teknokent.security.LoginProvisioner;
import com.dps.teknokent.security.institution.DevInstitutionLoginProvider;
import com.dps.teknokent.security.institution.OtgLoginProvider;
import com.dps.teknokent.service.AppUserService;
import com.dps.teknokent.service.NotificationService;
import com.dps.teknokent.service.ObjectStorage;
import com.dps.teknokent.service.UserDeletionCleanupService;
import com.dps.teknokent.service.UserDeletionService;
import com.dps.teknokent.util.MeetingSlotTimes;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class UserDeletionIntegrationTest {

	private static final String UID = "uid-of-the-deleted-person";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private UserDeletionAuditRepository auditRepository;
	@Autowired
	private UserDeletionCleanupRepository cleanupRepository;
	@Autowired
	private UserDeletionCleanupService cleanupService;
	@Autowired
	private AppUserService appUserService;
	@Autowired
	private NotificationService notificationService;
	@PersistenceContext
	private EntityManager entityManager;

	@MockitoBean
	private LoginProvisioner loginProvisioner;
	@MockitoBean
	private ObjectStorage objectStorage;

	private AppUser admin;

	@BeforeEach
	void setUp() {
		admin = user(UserRole.ADMIN, "Admin Person", null);
		when(loginProvisioner.uidForEmail(anyString())).thenReturn(Optional.empty());
	}

	// ---------------------------------------------------------------- what goes and what stays

	@Test
	void theAccountBecomesATombstoneWithNoPersonalDataAndItsOwnDataIsGone() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", UID);
		String email = target.getEmail();
		target.setPhone("+905551112233");
		target.setBio("About me");
		target.setLinkedinUrl("https://linkedin.com/in/deniz");
		target.setJobTitle("Founder");
		target.getExpertise().add("Fintech");
		identity(target, OtgLoginProvider.ID);
		draft(UID);
		notificationService.create(target, "For the person", "Only they read this", null);
		feedback(target);
		StoredDocument cv = document(target.getId(), null, DocumentKind.CV, null);
		// Their own consent, one given at signup before the account existed, and one a founder gave for them.
		consent(target.getId(), UID, target.getId());
		consent(null, UID, null);
		consent(admin.getId(), "uid-admin", target.getId());
		DataProcessingConsent someoneElses = consent(admin.getId(), "uid-admin", admin.getId());
		flushAndClear();

		delete(admin, target.getId(), email)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.deletedUserId").value(target.getId().toString()))
				.andExpect(jsonPath("$.cleanupPending").value(false));

		AppUser tombstone = userRepository.findById(target.getId()).orElseThrow();
		assertThat(tombstone.getStatus()).isEqualTo(UserAccountStatus.DELETED);
		assertThat(tombstone.getFullName()).isEqualTo(AppUser.DELETED_FULL_NAME);
		assertThat(tombstone.getEmail()).isEqualTo(AppUser.deletedEmailFor(target.getId())).isNotEqualTo(email);
		assertThat(tombstone.getFirebaseUid()).isNull();
		assertThat(tombstone.getPhone()).isNull();
		assertThat(tombstone.getBio()).isNull();
		assertThat(tombstone.getLinkedinUrl()).isNull();
		assertThat(tombstone.getJobTitle()).isNull();
		assertThat(tombstone.getExpertise()).isEmpty();
		assertThat(tombstone.activePermissions()).isEmpty();
		assertThat(tombstone.getSignInsRevokedAt()).isNotNull();

		assertThat(count("select count(i) from AppUserIdentity i where i.user.id = :id", target.getId())).isZero();
		assertThat(count("select count(n) from Notification n where n.recipient.id = :id", target.getId())).isZero();
		assertThat(count("select count(f) from PlatformFeedback f where f.author.id = :id", target.getId())).isZero();
		assertThat(entityManager.find(OnboardingDraft.class, UID)).isNull();
		assertThat(entityManager.createQuery("select count(c) from DataProcessingConsent c", Long.class)
				.getSingleResult()).isEqualTo(1L);
		assertThat(entityManager.find(DataProcessingConsent.class, someoneElses.getId())).isNotNull();
		assertThat(entityManager.find(StoredDocument.class, cv.getId())).isNull();
		verify(objectStorage).delete(cv.getS3Key());
		verify(loginProvisioner).deleteLogin(UID);
	}

	@Test
	void theAuditRowNamesOnlyIdsAndIsCompleteOnceTheCleanupIsDone() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", UID);
		String email = target.getEmail();
		flushAndClear();

		delete(admin, target.getId(), email).andExpect(status().isOk());

		UserDeletionAudit audit = auditRepository.findByDeletedUserId(target.getId()).getFirst();
		assertThat(audit.getDeletedById()).isEqualTo(admin.getId());
		assertThat(audit.getDeletedAt()).isNotNull();
		assertThat(audit.getCleanupCompletedAt()).isNotNull();
		assertThat(cleanupRepository.existsByAuditId(audit.getId())).isFalse();
		// The table has no column that could hold a name, an address or a uid.
		assertThat(UserDeletionAudit.class.getDeclaredFields())
				.extracting(Field::getName)
				.containsExactlyInAnyOrder("id", "deletedUserId", "deletedById", "deletedAt", "cleanupCompletedAt");
	}

	@Test
	void sharedHistoryStaysAndShowsTheDeletedName() throws Exception {
		AppUser mentor = user(UserRole.MENTOR, "Mert Demir", UID);
		String email = mentor.getEmail();
		AppUser mentee = user(UserRole.MENTEE, "Ayla Yurt", null);
		Organization startup = organization("Shared Startup", mentee);
		join(mentee, startup);
		MentorshipRequest open = request(mentee, startup, mentor, MentorshipRequestStatus.PENDING);
		MentorshipRequest accepted = request(mentee, startup, mentor, MentorshipRequestStatus.ACCEPTED);
		MentorshipRequestMessage message = message(accepted, mentor, "See you on Monday");
		Meeting held = meeting(startup, mentor, Instant.now().minus(3, ChronoUnit.DAYS), MeetingStatus.COMPLETED);
		Meeting planned = meeting(startup, mentor, Instant.now().plus(3, ChronoUnit.DAYS), MeetingStatus.SCHEDULED);
		Mentorship mentorship = mentorship(mentor, startup);
		Notification naming = notificationService.create(mentee, "Mert Demir sent a message", "From Mert Demir", null);
		flushAndClear();

		delete(admin, mentor.getId(), email).andExpect(status().isOk());

		MentorshipRequest closed = entityManager.find(MentorshipRequest.class, open.getId());
		assertThat(closed.getStatus()).isEqualTo(MentorshipRequestStatus.DECLINED);
		assertThat(closed.getMentor().getFullName()).isEqualTo(AppUser.DELETED_FULL_NAME);
		assertThat(entityManager.find(MentorshipRequest.class, accepted.getId()).getStatus())
				.isEqualTo(MentorshipRequestStatus.ACCEPTED);

		MentorshipRequestMessage kept = entityManager.find(MentorshipRequestMessage.class, message.getId());
		assertThat(kept.getBody()).isEqualTo("See you on Monday");
		assertThat(kept.getAuthor().getFullName()).isEqualTo(AppUser.DELETED_FULL_NAME);

		assertThat(entityManager.find(Meeting.class, held.getId()).getStatus()).isEqualTo(MeetingStatus.COMPLETED);
		assertThat(entityManager.find(Meeting.class, planned.getId()).getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		assertThat(entityManager.find(Mentorship.class, mentorship.getId()).getStatus())
				.isEqualTo(MentorshipStatus.CANCELLED);

		Notification rewritten = entityManager.find(Notification.class, naming.getId());
		assertThat(rewritten.getTitle()).isEqualTo(AppUser.DELETED_FULL_NAME + " sent a message");
		assertThat(rewritten.getBody()).isEqualTo("From " + AppUser.DELETED_FULL_NAME);

		// The mentee is told once, without the person's name.
		List<Notification> told = entityManager.createQuery(
				"select n from Notification n where n.recipient.id = :id and n.id <> :other", Notification.class)
				.setParameter("id", mentee.getId())
				.setParameter("other", naming.getId())
				.getResultList();
		assertThat(told).hasSize(1);
		assertThat(told.getFirst().getBody()).doesNotContain("Mert");

		// The other person's account and startup are untouched.
		AppUser untouched = userRepository.findById(mentee.getId()).orElseThrow();
		assertThat(untouched.getFullName()).isEqualTo("Ayla Yurt");
		assertThat(untouched.getStatus()).isEqualTo(UserAccountStatus.APPROVED);
		assertThat(untouched.getOrganization().getArchivedAt()).isNull();
	}

	@Test
	void aNameInSomeoneElsesNotificationIsReplacedWithoutOverflowingTheColumn() throws Exception {
		AppUser target = user(UserRole.MENTOR, "Ali B", UID);
		String email = target.getEmail();
		AppUser other = user(UserRole.MENTEE, "Other Person", null);
		Notification full = notificationService.create(other, "Ali B " + "x".repeat(154), "Ali B", null);
		flushAndClear();

		delete(admin, target.getId(), email).andExpect(status().isOk());

		Notification rewritten = entityManager.find(Notification.class, full.getId());
		assertThat(rewritten.getTitle()).hasSize(160).startsWith(AppUser.DELETED_FULL_NAME);
	}

	// Two people with one name cannot be told apart in a notification's text, so it is left as it was said.
	@Test
	void aNotificationThatCouldBeAboutANamesakeIsLeftAlone() throws Exception {
		AppUser target = user(UserRole.MENTOR, "Ahmet Yılmaz", UID);
		String email = target.getEmail();
		user(UserRole.MENTOR, "Ahmet Yılmaz", null);
		AppUser reader = user(UserRole.MENTEE, "Other Person", null);
		Notification about = notificationService.create(reader, "Ahmet Yılmaz sent a message", "From Ahmet Yılmaz",
				null);
		flushAndClear();

		delete(admin, target.getId(), email).andExpect(status().isOk());

		assertThat(entityManager.find(Notification.class, about.getId()).getTitle())
				.isEqualTo("Ahmet Yılmaz sent a message");
	}

	// "Ali Can" inside "Mehmet Ali Can" is another person's name; inside "Alican" it is no name at all.
	@Test
	void theNameIsReplacedOnlyWhereItStandsAsWholeWords() throws Exception {
		AppUser target = user(UserRole.MENTOR, "Ali Can", UID);
		String email = target.getEmail();
		AppUser reader = user(UserRole.MENTEE, "Other Person", null);
		Notification glued = notificationService.create(reader, "XAli Canx joined", "Ali Can, welcome", null);
		flushAndClear();

		delete(admin, target.getId(), email).andExpect(status().isOk());

		Notification after = entityManager.find(Notification.class, glued.getId());
		assertThat(after.getTitle()).isEqualTo("XAli Canx joined");
		assertThat(after.getBody()).isEqualTo(AppUser.DELETED_FULL_NAME + ", welcome");
	}

	@Test
	void aRecommendationKeepsItsRowButNotTheMentorsProfileCopy() throws Exception {
		AppUser mentor = user(UserRole.MENTOR, "Mert Demir", UID);
		String email = mentor.getEmail();
		AppUser mentee = user(UserRole.MENTEE, "Ayla Yurt", null);
		Organization startup = organization("Shared Startup", mentee);
		join(mentee, startup);
		MentorshipRequest request = request(mentee, startup, mentor, MentorshipRequestStatus.ACCEPTED);
		MentorshipRequestRecommendationRun run = new MentorshipRequestRecommendationRun();
		run.setRequest(request);
		run.setMatchingMethod("test");
		run.setGeneratedAt(Instant.now());
		entityManager.persist(run);
		MentorshipRequestRecommendationItem item = new MentorshipRequestRecommendationItem();
		item.setRun(run);
		item.setMentor(mentor);
		item.setRank(1);
		item.setMentorName("Mert Demir");
		item.setProfessionalTitle("CTO");
		item.setCompany("Demir Yazılım");
		item.getReasons().add("Mert has built two fintech products");
		entityManager.persist(item);
		flushAndClear();

		delete(admin, mentor.getId(), email).andExpect(status().isOk());

		MentorshipRequestRecommendationItem kept = entityManager.find(MentorshipRequestRecommendationItem.class,
				item.getId());
		assertThat(kept.getRank()).isEqualTo(1);
		assertThat(kept.getMentorName()).isEqualTo(AppUser.DELETED_FULL_NAME);
		assertThat(kept.getProfessionalTitle()).isEmpty();
		assertThat(kept.getCompany()).isEmpty();
		assertThat(kept.getReasons()).isEmpty();
	}

	// ---------------------------------------------------------------- startups

	// The hidden team of one behind an individual student is named after the student.
	@Test
	void aPersonalTeamDoesNotKeepTheStudentsName() throws Exception {
		AppUser student = user(UserRole.MENTEE, "Selin Arı", UID);
		String email = student.getEmail();
		Organization personal = organization("Selin Arı", student);
		personal.setPersonal(true);
		join(student, personal);
		flushAndClear();

		delete(admin, student.getId(), email).andExpect(status().isOk());

		Organization after = entityManager.find(Organization.class, personal.getId());
		assertThat(after.getName()).isEqualTo(AppUser.DELETED_FULL_NAME);
		assertThat(after.getArchivedAt()).isNotNull();
	}

	@Test
	void aTeammateWhoIsNotApprovedDoesNotInheritTheStartup() throws Exception {
		AppUser founder = user(UserRole.MENTEE, "Founder Person", UID);
		String email = founder.getEmail();
		AppUser waiting = user(UserRole.MENTEE, "Waiting Member", null);
		waiting.setStatus(UserAccountStatus.PENDING);
		Organization startup = organization("Team Startup", founder);
		join(founder, startup);
		join(waiting, startup);
		flushAndClear();

		delete(admin, founder.getId(), email).andExpect(status().isOk());

		Organization after = entityManager.find(Organization.class, startup.getId());
		assertThat(after.getFounder()).isNull();
		assertThat(after.getArchivedAt()).isNull();
	}

	@Test
	void aFounderWithTeammatesHandsTheStartupToTheLongestStandingMember() throws Exception {
		AppUser founder = user(UserRole.MENTEE, "Founder Person", UID);
		String email = founder.getEmail();
		AppUser newer = user(UserRole.MENTEE, "Newer Member", null);
		AppUser older = user(UserRole.MENTEE, "Older Member", null);
		Organization startup = organization("Team Startup", founder);
		join(founder, startup, Instant.now().minus(30, ChronoUnit.DAYS));
		join(newer, startup, Instant.now().minus(2, ChronoUnit.DAYS));
		join(older, startup, Instant.now().minus(20, ChronoUnit.DAYS));
		StoredDocument deck = document(founder.getId(), startup.getId(), DocumentKind.PITCH_DECK, null);
		StoredDocument cv = document(founder.getId(), startup.getId(), DocumentKind.CV, null);
		flushAndClear();

		delete(admin, founder.getId(), email).andExpect(status().isOk());

		Organization after = entityManager.find(Organization.class, startup.getId());
		assertThat(after.getFounder().getId()).isEqualTo(older.getId());
		assertThat(after.getArchivedAt()).isNull();
		assertThat(userRepository.findById(founder.getId()).orElseThrow().getOrganization()).isNull();
		assertThat(count("select count(m) from TeamMembership m where m.userId = :id and m.leftAt is null",
				founder.getId())).isZero();
		// The team keeps its pitch deck; the person's CV goes even though it hung on the startup.
		assertThat(entityManager.find(StoredDocument.class, deck.getId())).isNotNull();
		assertThat(entityManager.find(StoredDocument.class, cv.getId())).isNull();
		verify(objectStorage, never()).delete(deck.getS3Key());
	}

	@Test
	void aStartupLeftWithNobodyIsArchivedAndItsFilesGoWhileTheMentorsHistoryStays() throws Exception {
		AppUser founder = user(UserRole.MENTEE, "Solo Founder", UID);
		String email = founder.getEmail();
		AppUser mentor = user(UserRole.MENTOR, "Their Mentor", null);
		Organization startup = organization("Solo Startup", founder);
		startup.setInviteCode("SOLO-" + UUID.randomUUID().toString().substring(0, 8));
		join(founder, startup);
		StoredDocument deck = document(founder.getId(), startup.getId(), DocumentKind.PITCH_DECK, null);
		Meeting held = meeting(startup, mentor, Instant.now().minus(5, ChronoUnit.DAYS), MeetingStatus.COMPLETED);
		StoredDocument meetingFile = document(founder.getId(), startup.getId(), DocumentKind.MEETING_FILE,
				held.getId());
		Meeting planned = meeting(startup, mentor, Instant.now().plus(5, ChronoUnit.DAYS), MeetingStatus.SCHEDULED);
		flushAndClear();

		delete(admin, founder.getId(), email).andExpect(status().isOk());

		Organization after = entityManager.find(Organization.class, startup.getId());
		assertThat(after.getArchivedAt()).isNotNull();
		assertThat(after.getFounder()).isNull();
		assertThat(after.getInviteCode()).isNull();
		assertThat(after.getName()).isEqualTo("Solo Startup");
		assertThat(entityManager.find(StoredDocument.class, deck.getId())).isNull();
		assertThat(entityManager.find(StoredDocument.class, meetingFile.getId())).isNotNull();
		assertThat(entityManager.find(Meeting.class, held.getId()).getStatus()).isEqualTo(MeetingStatus.COMPLETED);
		assertThat(entityManager.find(Meeting.class, planned.getId()).getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		assertThat(count("select count(n) from Notification n where n.recipient.id = :id", mentor.getId()))
				.isEqualTo(1);
	}

	// ---------------------------------------------------------------- signing up again

	@Test
	void nothingIsLeftForANewSignInWithTheSameAddressToLinkTo() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", UID);
		String email = target.getEmail();
		identity(target, OtgLoginProvider.ID);
		flushAndClear();

		delete(admin, target.getId(), email).andExpect(status().isOk());

		// The three ways a login is matched to an account: by uid, by verified address, by institution identity.
		assertThat(userRepository.findByFirebaseUid(UID)).isEmpty();
		assertThat(userRepository.findByEmailIgnoreCase(email)).isEmpty();
		assertThat(count("select count(i) from AppUserIdentity i where i.user.id = :id", target.getId())).isZero();

		// And the address is free: a fresh account with it can be created.
		AppUser again = new AppUser();
		again.setFullName("Deniz Kaya");
		again.setEmail(email);
		again.setRole(UserRole.MENTEE);
		again.setStatus(UserAccountStatus.PENDING);
		again.setFirebaseUid("a-new-uid");
		AppUser saved = userRepository.saveAndFlush(again);
		assertThat(saved.getId()).isNotEqualTo(target.getId());
		assertThat(saved.getOrganization()).isNull();
	}

	// ---------------------------------------------------------------- ODTÜ links stay out of scope

	@Test
	void anAccountWithAnOdtuLoginIsRefusedAndItsLinkStays() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", UID);
		identity(target, DevInstitutionLoginProvider.ID);
		flushAndClear();

		delete(admin, target.getId(), target.getEmail())
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value(UserDeletionService.CODE_INSTITUTION_LINKED));

		assertUntouched(target);
		assertThat(count("select count(i) from AppUserIdentity i where i.user.id = :id", target.getId())).isOne();
		verify(loginProvisioner, never()).uidForEmail(anyString());
		verify(loginProvisioner, never()).deleteLogin(anyString());
	}

	@Test
	void anAccountOnTheOdtuRosterIsRefusedAndTheRosterRecordStays() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", UID);
		InstitutionPerson person = new InstitutionPerson(DevInstitutionLoginProvider.ID, "roster-" + target.getId());
		person.setFullName("Deniz Kaya");
		person.setEmail(target.getEmail());
		person.setSource(InstitutionDataSource.IMPORT);
		person.setSyncedAt(Instant.now());
		person.setUser(target);
		entityManager.persist(person);
		flushAndClear();

		delete(admin, target.getId(), target.getEmail())
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value(UserDeletionService.CODE_INSTITUTION_LINKED));

		assertUntouched(target);
		InstitutionPerson roster = entityManager.find(InstitutionPerson.class, person.getId());
		assertThat(roster.getUser().getId()).isEqualTo(target.getId());
		assertThat(roster.getFullName()).isEqualTo("Deniz Kaya");
		assertThat(roster.getEmail()).isEqualTo(target.getEmail());
		verify(loginProvisioner, never()).deleteLogin(anyString());
	}

	@Test
	void aDeletedAccountIsNotInTheAdminsAccountList() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", UID);
		String email = target.getEmail();
		flushAndClear();

		delete(admin, target.getId(), email).andExpect(status().isOk());

		assertThat(appUserService.findAll(admin.getId(), null, null)).noneMatch(row -> row.id().equals(target.getId()));
	}

	// ---------------------------------------------------------------- who may, and whom

	@Test
	void onlyAnAdminSignedInAsThemselvesMayDelete() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", UID);
		AppUser coordinator = user(UserRole.COORDINATOR, "Coordinator Person", null);
		flushAndClear();

		mockMvc.perform(post("/api/admin/users/{id}/delete", target.getId())
				.contentType(MediaType.APPLICATION_JSON).content(body(target.getEmail())))
				.andExpect(status().isUnauthorized());
		delete(coordinator, target.getId(), target.getEmail()).andExpect(status().isForbidden());
		delete(target, target.getId(), target.getEmail()).andExpect(status().isForbidden());
		// A login without an account cannot do it, whatever actor it names.
		mockMvc.perform(post("/api/admin/users/{id}/delete", target.getId())
				.with(SecurityMockMvcRequestPostProcessors.user("someone").roles("ADMIN"))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"confirmEmail\":\"" + target.getEmail() + "\",\"actorId\":\"" + admin.getId() + "\"}"))
				.andExpect(status().isForbidden());

		assertUntouched(target);
	}

	@Test
	void anAdminWhoIsNotApprovedMayNotDelete() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", UID);
		admin.setStatus(UserAccountStatus.PENDING);
		userRepository.saveAndFlush(admin);
		flushAndClear();

		delete(admin, target.getId(), target.getEmail()).andExpect(status().isForbidden());

		assertUntouched(target);
	}

	@Test
	void anAdminCannotDeleteThemselvesOrAnotherAdmin() throws Exception {
		AppUser otherAdmin = user(UserRole.ADMIN, "Other Admin", "other-admin-uid");
		AppUser alsoAdmin = user(UserRole.MENTOR, "Mentor And Admin", "mentor-admin-uid");
		alsoAdmin.grant(UserRole.ADMIN, PermissionSource.ADMIN, Instant.now());
		userRepository.saveAndFlush(alsoAdmin);
		flushAndClear();

		delete(admin, admin.getId(), admin.getEmail())
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value(UserDeletionService.CODE_SELF));
		delete(admin, otherAdmin.getId(), otherAdmin.getEmail())
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value(UserDeletionService.CODE_ADMIN));
		delete(admin, alsoAdmin.getId(), alsoAdmin.getEmail())
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value(UserDeletionService.CODE_ADMIN));

		assertThat(userRepository.findById(admin.getId()).orElseThrow().getStatus())
				.isEqualTo(UserAccountStatus.APPROVED);
		assertThat(userRepository.findById(otherAdmin.getId()).orElseThrow().getFirebaseUid())
				.isEqualTo("other-admin-uid");
		assertThat(userRepository.findById(alsoAdmin.getId()).orElseThrow().getFirebaseUid())
				.isEqualTo("mentor-admin-uid");
		assertThat(auditRepository.findByDeletedUserId(otherAdmin.getId())).isEmpty();
		assertThat(auditRepository.findByDeletedUserId(alsoAdmin.getId())).isEmpty();
	}

	@Test
	void theTypedAddressMustBeTheUsers() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", UID);
		flushAndClear();

		delete(admin, target.getId(), "someone.else@example.test")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value(UserDeletionService.CODE_EMAIL_MISMATCH));
		delete(admin, target.getId(), "   ").andExpect(status().isBadRequest());
		assertUntouched(target);

		// Case and surrounding spaces do not matter.
		delete(admin, target.getId(), "  " + target.getEmail().toUpperCase(Locale.ROOT) + " ")
				.andExpect(status().isOk());
	}

	@Test
	void aDeletedAccountCannotBeDeletedAgainAndAnUnknownOneIsNotFound() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", UID);
		String email = target.getEmail();
		flushAndClear();
		delete(admin, target.getId(), email).andExpect(status().isOk());

		delete(admin, target.getId(), AppUser.deletedEmailFor(target.getId()))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value(UserDeletionService.CODE_ALREADY_DELETED));
		delete(admin, UUID.randomUUID(), email).andExpect(status().isNotFound());
		assertThat(auditRepository.findByDeletedUserId(target.getId())).hasSize(1);
	}

	// ---------------------------------------------------------------- failures outside the database

	@Test
	void whenFirebaseCannotBeAskedNothingIsChanged() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", UID);
		flushAndClear();
		when(loginProvisioner.uidForEmail(anyString()))
				.thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Firebase is down"));

		delete(admin, target.getId(), target.getEmail()).andExpect(status().isBadGateway());

		assertUntouched(target);
		verify(loginProvisioner, never()).deleteLogin(anyString());
	}

	@Test
	void aLoginFoundOnlyByAddressIsRemovedToo() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", null);
		String email = target.getEmail();
		flushAndClear();
		when(loginProvisioner.uidForEmail(email)).thenReturn(Optional.of("login-never-linked"));

		delete(admin, target.getId(), email).andExpect(status().isOk());

		verify(loginProvisioner).deleteLogin("login-never-linked");
	}

	@Test
	void aFirebaseOrStorageFailureAfterTheCommitLeavesJobsThatTheRetryFinishes() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", UID);
		String email = target.getEmail();
		StoredDocument cv = document(target.getId(), null, DocumentKind.CV, null);
		flushAndClear();
		doThrow(new IllegalStateException("Firebase could not delete the login: INTERNAL_ERROR"))
				.when(loginProvisioner).deleteLogin(UID);
		doThrow(new IllegalStateException("The file could not be deleted.")).when(objectStorage).delete(cv.getS3Key());

		delete(admin, target.getId(), email)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.cleanupPending").value(true));

		// The account is gone all the same; only the outside leftovers wait.
		assertThat(userRepository.findById(target.getId()).orElseThrow().getStatus())
				.isEqualTo(UserAccountStatus.DELETED);
		UserDeletionAudit audit = auditRepository.findByDeletedUserId(target.getId()).getFirst();
		assertThat(audit.getCleanupCompletedAt()).isNull();
		entityManager.clear();
		List<UserDeletionCleanup> waiting = cleanupRepository.findByAuditIdOrderByCreatedAtAsc(audit.getId());
		assertThat(waiting).extracting(UserDeletionCleanup::getKind)
				.containsExactlyInAnyOrder(UserDeletionCleanupKind.FIREBASE_LOGIN,
						UserDeletionCleanupKind.STORED_OBJECT);
		assertThat(waiting).allSatisfy(job -> {
			assertThat(job.getAttempts()).isEqualTo(1);
			assertThat(job.getNextAttemptAt()).isAfter(Instant.now());
			assertThat(job.getLastError()).isNotBlank();
		});

		// Not due yet: the retry leaves them alone.
		cleanupService.retryDue();
		assertThat(cleanupRepository.existsByAuditId(audit.getId())).isTrue();

		doNothing().when(loginProvisioner).deleteLogin(UID);
		doNothing().when(objectStorage).delete(cv.getS3Key());
		makeEveryJobDue();
		cleanupService.retryDue();

		flushAndClear();
		assertThat(cleanupRepository.existsByAuditId(audit.getId())).isFalse();
		assertThat(auditRepository.findById(audit.getId()).orElseThrow().getCleanupCompletedAt()).isNotNull();
	}

	@Test
	void aLoginThatANewAccountUsesAgainIsKept() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", UID);
		String email = target.getEmail();
		flushAndClear();
		doThrow(new IllegalStateException("Firebase could not delete the login: INTERNAL_ERROR"))
				.when(loginProvisioner).deleteLogin(UID);
		delete(admin, target.getId(), email).andExpect(jsonPath("$.cleanupPending").value(true));
		clearInvocations(loginProvisioner);

		// The person signs up again with the same login before the retry runs.
		AppUser again = new AppUser();
		again.setFullName("Deniz Kaya");
		again.setEmail(email);
		again.setRole(UserRole.MENTEE);
		again.setFirebaseUid(UID);
		userRepository.saveAndFlush(again);
		makeEveryJobDue();

		cleanupService.retryDue();

		verify(loginProvisioner, never()).deleteLogin(any());
		assertThat(cleanupRepository.count()).isZero();
		assertThat(userRepository.findByFirebaseUid(UID)).isPresent();
	}

	@Test
	void anIskurInternsOnboardingFormAndFilesGoWithThem() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Mert Demir", null);
		StoredDocument cv = document(target.getId(), null, DocumentKind.ISKUR_DOCUMENT, null);
		IskurOnboarding form = new IskurOnboarding(UUID.randomUUID(), target.getId(), Instant.now());
		form.setCvDocumentId(cv.getId());
		form.setWantsLeadership(true);
		form.setLeadershipMotivation("Planlamayı severim.");
		form.getRanges().add(new IskurScheduleRange((short) 1, (short) 540, (short) 990));
		form.getTeamRoles().add(IskurTeamRolePreference.PLANNER);
		entityManager.persist(form);
		flushAndClear();

		delete(admin, target.getId(), target.getEmail()).andExpect(status().isOk());

		assertThat(count("select count(o) from IskurOnboarding o where o.userId = :id", target.getId())).isZero();
		assertThat(entityManager.find(StoredDocument.class, cv.getId())).isNull();
		verify(objectStorage).delete(cv.getS3Key());
	}

	@Test
	void aTeamAnnouncementAndItsWaitingMailGoWithTheInternAndWhoeverSentItIsForgotten() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Mert Demir", null);
		AppUser other = user(UserRole.MENTEE, "Ayşe Yılmaz", null);
		UUID program = UUID.randomUUID();
		UUID team = UUID.randomUUID();
		OfficeHoursMailOutbox mail = new OfficeHoursMailOutbox();
		mail.setId(UUID.randomUUID());
		mail.setToAddress(target.getEmail());
		mail.setSubject("Ekibin belli oldu: Medya");
		mail.setBody("Merhaba");
		mail.setNextAttemptAt(Instant.now());
		mail.setCreatedAt(Instant.now());
		entityManager.persist(mail);
		IskurTeamAnnouncement own = new IskurTeamAnnouncement(program, target.getId());
		own.tell(team, other.getId(), mail.getId(), Instant.now());
		entityManager.persist(own);
		IskurTeamAnnouncement sentByTarget = new IskurTeamAnnouncement(program, other.getId());
		sentByTarget.tell(team, target.getId(), null, Instant.now());
		entityManager.persist(sentByTarget);
		flushAndClear();

		delete(admin, target.getId(), target.getEmail()).andExpect(status().isOk());

		assertThat(entityManager.find(IskurTeamAnnouncement.class, own.getId())).isNull();
		assertThat(entityManager.find(OfficeHoursMailOutbox.class, mail.getId())).isNull();
		assertThat(entityManager.find(IskurTeamAnnouncement.class, sentByTarget.getId()).getAnnouncedBy()).isNull();
	}

	@Test
	void aWaitingMailToSomeoneElseNoLongerNamesTheDeletedLeader() throws Exception {
		AppUser leader = user(UserRole.MENTEE, "Yasemin Karaca", null);
		AppUser member = user(UserRole.MENTEE, "Mert Demir", null);
		OfficeHoursMailOutbox mail = new OfficeHoursMailOutbox();
		mail.setId(UUID.randomUUID());
		mail.setToAddress(member.getEmail());
		mail.setSubject("Yasemin Karaca: Medya");
		mail.setBody("Ekibin belli oldu: Medya. Liderin: Yasemin Karaca. Yasemin Karacaoğlu kalır.");
		mail.setAttempts(2);
		mail.setNextAttemptAt(Instant.now());
		mail.setCreatedAt(Instant.now());
		entityManager.persist(mail);
		flushAndClear();

		delete(admin, leader.getId(), leader.getEmail()).andExpect(status().isOk());

		OfficeHoursMailOutbox kept = entityManager.find(OfficeHoursMailOutbox.class, mail.getId());
		assertThat(kept.getSubject()).isEqualTo(AppUser.DELETED_FULL_NAME + ": Medya");
		assertThat(kept.getBody()).isEqualTo("Ekibin belli oldu: Medya. Liderin: " + AppUser.DELETED_FULL_NAME
				+ ". Yasemin Karacaoğlu kalır.");
		assertThat(kept.getAttempts()).isEqualTo(2);
	}

	@Test
	void aStudentsPrismScoreGoesWithThemAndTheirDecisionsKeepNoName() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Mert Demir", null);
		AppUser other = user(UserRole.MENTEE, "Ayşe Yılmaz", null);
		UUID program = UUID.randomUUID();
		com.dps.teknokent.entity.PrismTrainingReview own = new com.dps.teknokent.entity.PrismTrainingReview();
		own.setId(UUID.randomUUID());
		own.setProgramId(program);
		own.setUserId(target.getId());
		own.setScore("62/100");
		entityManager.persist(own);
		com.dps.teknokent.entity.PrismTrainingReview decided = new com.dps.teknokent.entity.PrismTrainingReview();
		decided.setId(UUID.randomUUID());
		decided.setProgramId(program);
		decided.setUserId(other.getId());
		decided.setDecision(com.dps.teknokent.domain.PrismDecision.RETAKE);
		decided.setDecidedAt(Instant.now());
		decided.setDecidedBy(target.getId());
		entityManager.persist(decided);
		com.dps.teknokent.entity.PrismTrainingLink link = new com.dps.teknokent.entity.PrismTrainingLink();
		link.setProgramId(program);
		link.setUrl("https://prism.example.test/egitim");
		link.setUpdatedAt(Instant.now());
		link.setUpdatedBy(target.getId());
		entityManager.persist(link);
		flushAndClear();

		delete(admin, target.getId(), target.getEmail()).andExpect(status().isOk());

		assertThat(entityManager.find(com.dps.teknokent.entity.PrismTrainingReview.class, own.getId())).isNull();
		assertThat(entityManager.find(com.dps.teknokent.entity.PrismTrainingReview.class, decided.getId())
				.getDecidedBy()).isNull();
		assertThat(entityManager.find(com.dps.teknokent.entity.PrismTrainingLink.class, program).getUpdatedBy())
				.isNull();
	}

	@Test
	void theFilesAnInternHandedInWithTheirTasksGoWithThem() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Mert Demir", null);
		StoredDocument handedIn = document(target.getId(), null, DocumentKind.ISKUR_TASK_OUTPUT, null);
		entityManager.persist(new IskurTaskOutput(UUID.randomUUID(), handedIn.getId(), target.getId(),
				Instant.now()));
		flushAndClear();

		delete(admin, target.getId(), target.getEmail()).andExpect(status().isOk());

		assertThat(count("select count(o) from IskurTaskOutput o where o.uploadedBy = :id", target.getId()))
				.isZero();
		assertThat(entityManager.find(StoredDocument.class, handedIn.getId())).isNull();
		verify(objectStorage).delete(handedIn.getS3Key());
	}

	@Test
	void aPeerMentorsEvidenceGoesWithThemFilesAndLinks() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Mert Demir", null);
		StoredDocument transcript = document(target.getId(), null, DocumentKind.PEER_EVIDENCE, null);
		PeerMentorDocument file = peerEvidence(target, PeerEvidenceType.TRANSCRIPT);
		file.setDocumentId(transcript.getId());
		PeerMentorDocument link = peerEvidence(target, PeerEvidenceType.PORTFOLIO);
		link.setUrl("https://github.com/mertdemir");
		entityManager.persist(file);
		entityManager.persist(link);
		flushAndClear();

		delete(admin, target.getId(), target.getEmail()).andExpect(status().isOk());

		assertThat(count("select count(d) from PeerMentorDocument d where d.userId = :id", target.getId())).isZero();
		assertThat(entityManager.find(StoredDocument.class, transcript.getId())).isNull();
		verify(objectStorage).delete(transcript.getS3Key());
	}

	@Test
	void aPeerMentorsReportsGoWithThemAndActivitiesLoseADeletedMenteesName() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Mert Demir", null);
		AppUser otherMentor = user(UserRole.MENTEE, "Kemal Arslan", null);
		AppUser mentee = user(UserRole.MENTEE, "Ayşe Yıldız", null);
		PeerMeetingReport written = meetingReport(target, mentee);
		PeerMeetingReport aboutSomeoneElse = meetingReport(otherMentor, mentee);
		PeerDailyReport day = new PeerDailyReport();
		day.setId(UUID.randomUUID());
		day.setMentorId(target.getId());
		day.setReportDate(LocalDate.of(2026, 11, 12));
		day.getSkills().add(PeerMentorSkill.EMPATHY);
		day.setCreatedAt(Instant.now());
		day.setUpdatedAt(Instant.now());
		PeerWeeklyReport week = new PeerWeeklyReport();
		week.setId(UUID.randomUUID());
		week.setMentorId(target.getId());
		week.setWeekStart(LocalDate.of(2026, 11, 9));
		week.setCreatedAt(Instant.now());
		week.setUpdatedAt(Instant.now());
		PeerActivity own = activity(target, null);
		PeerActivity naming = activity(otherMentor, target);
		entityManager.persist(written);
		entityManager.persist(aboutSomeoneElse);
		entityManager.persist(day);
		entityManager.persist(week);
		entityManager.persist(own);
		entityManager.persist(naming);
		flushAndClear();

		delete(admin, target.getId(), target.getEmail()).andExpect(status().isOk());

		assertThat(entityManager.find(PeerMeetingReport.class, written.getId())).isNull();
		assertThat(count("select count(a) from PeerMeetingReportAction a where a.report.id = :id", written.getId()))
				.isZero();
		assertThat(entityManager.find(PeerMeetingReport.class, aboutSomeoneElse.getId())).isNotNull();
		assertThat(entityManager.find(PeerDailyReport.class, day.getId())).isNull();
		assertThat(entityManager.find(PeerWeeklyReport.class, week.getId())).isNull();
		assertThat(entityManager.find(PeerActivity.class, own.getId())).isNull();
		assertThat(entityManager.find(PeerActivity.class, naming.getId()).getMenteeId()).isNull();
	}

	@Test
	void theMeetingReportsAboutADeletedMenteeGoWithThemAndSentWeeksForgetThem() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Ayşe Yıldız", null);
		AppUser peerMentor = user(UserRole.MENTEE, "Mert Demir", null);
		request(target, organization("Ayşe Yıldız", target), peerMentor, MentorshipRequestStatus.ACCEPTED);
		PeerMeetingReport about = meetingReport(peerMentor, target);
		PeerWeeklyReport sentWeek = new PeerWeeklyReport();
		sentWeek.setId(UUID.randomUUID());
		sentWeek.setMentorId(peerMentor.getId());
		sentWeek.setWeekStart(LocalDate.of(2026, 11, 9));
		sentWeek.setStatus(PeerReportStatus.IN_REVIEW);
		UUID otherMentee = UUID.randomUUID();
		sentWeek.setSummarySnapshot("""
				{"meetings":2,"firstMeetings":2,"followUpMeetings":0,
				 "mentees":[{"id":"%1$s","fullName":"Ayşe Yıldız"},{"id":"%2$s","fullName":"Deniz Arslan"}],
				 "meetingReportsSent":2,"meetingReportsTotal":2,"activities":0,"activityTypes":[],"recordedMinutes":60,
				 "skills":[],
				 "outcomes":[{"menteeId":"%1$s","fullName":"Ayşe Yıldız","meetings":1,
				   "reports":[{"meetingId":"%2$s","scheduledAt":"2026-11-12T08:00:00Z","outcome":"Hedef listesi"}],
				   "actionsDone":0,"actionsTotal":0}]}
				""".formatted(target.getId(), otherMentee));
		sentWeek.setCreatedAt(Instant.now());
		sentWeek.setUpdatedAt(Instant.now());
		entityManager.persist(about);
		entityManager.persist(sentWeek);
		flushAndClear();

		delete(admin, target.getId(), target.getEmail()).andExpect(status().isOk());

		assertThat(entityManager.find(PeerMeetingReport.class, about.getId())).isNull();
		String snapshot = entityManager.find(PeerWeeklyReport.class, sentWeek.getId()).getSummarySnapshot();
		assertThat(snapshot).doesNotContain(target.getId().toString(), "Ayşe", "Hedef listesi")
				.contains("Deniz Arslan", "\"meetings\":2");
	}

	// ---------------------------------------------------------------- what is still open with them

	@Test
	void aRequestThePersonSentIsWithdrawnTheirTeamGoesOnAndTheMentorIsToldOnce() throws Exception {
		AppUser member = user(UserRole.MENTEE, "Deniz Kaya", UID);
		String email = member.getEmail();
		AppUser founder = user(UserRole.MENTEE, "Team Founder", null);
		AppUser mentor = user(UserRole.MENTOR, "Their Mentor", null);
		Organization startup = organization("Going On", founder);
		join(founder, startup);
		join(member, startup);
		MentorshipRequest waiting = request(member, startup, mentor, MentorshipRequestStatus.PENDING);
		MentorshipRequest moreInfo = request(member, startup, mentor, MentorshipRequestStatus.MORE_INFO_REQUESTED);
		MentorshipRequest answered = request(member, startup, mentor, MentorshipRequestStatus.DECLINED);
		flushAndClear();

		delete(admin, member.getId(), email).andExpect(status().isOk());

		assertThat(entityManager.find(MentorshipRequest.class, waiting.getId()).getStatus())
				.isEqualTo(MentorshipRequestStatus.WITHDRAWN);
		assertThat(entityManager.find(MentorshipRequest.class, moreInfo.getId()).getStatus())
				.isEqualTo(MentorshipRequestStatus.WITHDRAWN);
		assertThat(entityManager.find(MentorshipRequest.class, answered.getId()).getStatus())
				.isEqualTo(MentorshipRequestStatus.DECLINED);
		// A member who was not the founder leaves the team as it was.
		Organization after = entityManager.find(Organization.class, startup.getId());
		assertThat(after.getFounder().getId()).isEqualTo(founder.getId());
		assertThat(after.getArchivedAt()).isNull();
		List<Notification> told = entityManager.createQuery(
				"select n from Notification n where n.recipient.id = :id", Notification.class)
				.setParameter("id", mentor.getId())
				.getResultList();
		assertThat(told).hasSize(1);
		assertThat(told.getFirst().getHref()).isEqualTo("/mentor-dashboard");
		assertThat(told.getFirst().getBody()).doesNotContain("Deniz");
	}

	@Test
	void aCancelNoteGoesWithTheOneWhoWroteItAndTheCancelStays() throws Exception {
		AppUser target = user(UserRole.MENTEE, "Deniz Kaya", null);
		AppUser mentor = user(UserRole.MENTEE, "Mert Demir", null);
		Organization personal = organization("Deniz Kaya", target);
		Instant start = Instant.now().minus(3, ChronoUnit.DAYS);
		Meeting theirs = meeting(personal, mentor, start, MeetingStatus.SCHEDULED);
		theirs.cancel(target, start.minus(2, ChronoUnit.HOURS), PeerSessionCancelCategory.PERSONAL, "Kendi notum");
		Meeting mentors = meeting(personal, mentor, start.minus(7, ChronoUnit.DAYS), MeetingStatus.SCHEDULED);
		mentors.cancel(mentor, start.minus(8, ChronoUnit.DAYS), PeerSessionCancelCategory.OTHER, "Mentörün notu");
		flushAndClear();

		delete(admin, target.getId(), target.getEmail()).andExpect(status().isOk());

		Meeting kept = entityManager.find(Meeting.class, theirs.getId());
		assertThat(kept.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		assertThat(kept.getCancelCategory()).isEqualTo(PeerSessionCancelCategory.PERSONAL);
		assertThat(kept.isCancelledLate()).isTrue();
		assertThat(kept.getCancelNote()).isNull();
		assertThat(entityManager.find(Meeting.class, mentors.getId()).getCancelNote()).isEqualTo("Mentörün notu");
	}

	@Test
	void aPlannedSessionWhoseRecordingBotIsAlreadyInTheRoomSendsItOutKeepingNothingWhenItsMentorIsDeleted()
			throws Exception {
		AppUser mentor = user(UserRole.MENTOR, "Mert Demir", UID);
		String email = mentor.getEmail();
		AppUser mentee = user(UserRole.MENTEE, "Ayla Yurt", null);
		Organization startup = organization("Shared Startup", mentee);
		join(mentee, startup);
		// The bot joins a few minutes before the start, so the session is still ahead when the deletion runs.
		Meeting recorded = meeting(startup, mentor, Instant.now().plus(3, ChronoUnit.MINUTES), MeetingStatus.SCHEDULED);
		recorded.setMeetLink("https://meet.google.com/abc-defg-hij");
		recorded.setRecordConsentMentorAt(Instant.now().minus(1, ChronoUnit.DAYS));
		recorded.setRecordConsentMenteeAt(Instant.now().minus(1, ChronoUnit.DAYS));
		recorded.setBotDispatchedAt(Instant.now().minus(1, ChronoUnit.MINUTES));
		flushAndClear();

		delete(admin, mentor.getId(), email).andExpect(status().isOk());

		Meeting closed = entityManager.find(Meeting.class, recorded.getId());
		assertThat(closed.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		assertThat(closed.getRecordingStoppedAt()).isNotNull();
		// Nothing the bot heard is stored about a deleted person.
		assertThat(closed.getRecordingDeletedAt()).isNotNull();
	}

	@Test
	void aDeletedStudentsRecordedPeerSessionsGoNowAndALiveSessionsBotLeavesKeepingNothing() throws Exception {
		AppUser mentee = user(UserRole.MENTEE, "Ayla Yurt", UID);
		String email = mentee.getEmail();
		AppUser mentor = user(UserRole.MENTOR, "Mert Demir", null);
		AppUser founder = user(UserRole.MENTEE, "Team Founder", null);
		Organization startup = organization("Shared Startup", founder);
		join(founder, startup);
		join(mentee, startup);
		MentorshipRequest peer = request(mentee, startup, mentor, MentorshipRequestStatus.ACCEPTED);
		Instant agreed = Instant.now().minus(3, ChronoUnit.DAYS);
		// Held two days ago and recorded: well inside the retention period.
		Meeting held = meeting(startup, mentor, Instant.now().minus(2, ChronoUnit.DAYS), MeetingStatus.COMPLETED);
		held.setMentorshipRequest(peer);
		held.setRecordConsentMentorAt(agreed);
		held.setRecordConsentMenteeAt(agreed);
		held.setBotDispatchedAt(held.getScheduledAt().minus(2, ChronoUnit.MINUTES));
		held.setRecordingStoppedAt(held.getScheduledAt().plus(40, ChronoUnit.MINUTES));
		MeetingAssistantShare recording = MeetingAssistantShare.emptyFor(held);
		recording.setTranscriptS3Key("meetings/held/transcript.json");
		recording.setReportS3Key("meetings/held/report.json");
		entityManager.persist(recording);
		// Started ten minutes ago with the bot in the room: not ahead any more, so not cancelled with the plans.
		Meeting live = meeting(startup, mentor, Instant.now().minus(10, ChronoUnit.MINUTES), MeetingStatus.SCHEDULED);
		live.setMentorshipRequest(peer);
		live.setMeetLink("https://meet.google.com/abc-defg-hij");
		live.setRecordConsentMentorAt(agreed);
		live.setRecordConsentMenteeAt(agreed);
		live.setBotDispatchedAt(Instant.now().minus(12, ChronoUnit.MINUTES));
		// A team meeting nobody was asked to record: its notes are the team's and stay.
		Meeting teamMeeting = meeting(startup, mentor, Instant.now().minus(5, ChronoUnit.DAYS),
				MeetingStatus.COMPLETED);
		teamMeeting.setMentorshipRequest(peer);
		MeetingAssistantShare teamNotes = MeetingAssistantShare.emptyFor(teamMeeting);
		teamNotes.setTranscriptS3Key("meetings/team/transcript.json");
		entityManager.persist(teamNotes);
		// Two other students' recorded session: nothing to do with the deleted person.
		AppUser otherMentee = user(UserRole.MENTEE, "Kerem Ates", null);
		MentorshipRequest others = request(otherMentee, startup, mentor, MentorshipRequestStatus.ACCEPTED);
		Meeting othersHeld = meeting(startup, mentor, Instant.now().minus(1, ChronoUnit.DAYS),
				MeetingStatus.COMPLETED);
		othersHeld.setMentorshipRequest(others);
		othersHeld.setRecordConsentMentorAt(agreed);
		othersHeld.setRecordConsentMenteeAt(agreed);
		MeetingAssistantShare othersRecording = MeetingAssistantShare.emptyFor(othersHeld);
		othersRecording.setTranscriptS3Key("meetings/others/transcript.json");
		entityManager.persist(othersRecording);
		flushAndClear();

		delete(admin, mentee.getId(), email).andExpect(status().isOk());

		assertThat(entityManager.find(MeetingAssistantShare.class, recording.getId())).isNull();
		assertThat(entityManager.find(Meeting.class, held.getId()).getRecordingDeletedAt()).isNotNull();
		verify(objectStorage).delete("meetings/held/transcript.json");
		verify(objectStorage).delete("meetings/held/report.json");
		Meeting stillOn = entityManager.find(Meeting.class, live.getId());
		assertThat(stillOn.getRecordingStoppedAt()).isNotNull();
		assertThat(stillOn.getRecordingDeletedAt()).isNotNull();
		assertThat(stillOn.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		assertThat(entityManager.find(MeetingAssistantShare.class, teamNotes.getId())).isNotNull();
		assertThat(entityManager.find(Meeting.class, teamMeeting.getId()).getRecordingDeletedAt()).isNull();
		verify(objectStorage, never()).delete("meetings/team/transcript.json");
		assertThat(entityManager.find(MeetingAssistantShare.class, othersRecording.getId())).isNotNull();
		assertThat(entityManager.find(Meeting.class, othersHeld.getId()).getRecordingDeletedAt()).isNull();
		verify(objectStorage, never()).delete("meetings/others/transcript.json");
	}

	@Test
	void aMentorsWaitingMeetingProposalIsWithdrawnAndOnlyApprovedTeamMembersAreTold() throws Exception {
		AppUser mentor = user(UserRole.MENTOR, "Mert Demir", UID);
		String email = mentor.getEmail();
		AppUser founder = user(UserRole.MENTEE, "Ayla Yurt", null);
		AppUser waitingMember = user(UserRole.MENTEE, "Waiting Member", null);
		waitingMember.setStatus(UserAccountStatus.PENDING);
		Organization startup = organization("Shared Startup", founder);
		join(founder, startup);
		join(waitingMember, startup);
		MeetingProposal waiting = proposal(startup, mentor, MeetingProposalStatus.PENDING);
		MeetingProposal declined = proposal(startup, mentor, MeetingProposalStatus.DECLINED);
		flushAndClear();

		delete(admin, mentor.getId(), email).andExpect(status().isOk());

		assertThat(entityManager.find(MeetingProposal.class, waiting.getId()).getStatus())
				.isEqualTo(MeetingProposalStatus.WITHDRAWN);
		assertThat(entityManager.find(MeetingProposal.class, declined.getId()).getStatus())
				.isEqualTo(MeetingProposalStatus.DECLINED);
		List<Notification> told = entityManager.createQuery(
				"select n from Notification n where n.recipient.id = :id", Notification.class)
				.setParameter("id", founder.getId())
				.getResultList();
		assertThat(told).hasSize(1);
		assertThat(told.getFirst().getHref()).isEqualTo("/mentorships");
		assertThat(count("select count(n) from Notification n where n.recipient.id = :id", waitingMember.getId()))
				.isZero();
	}

	// A program's syllabus and a meeting's file are used by other people; a loose file of the person's is not.
	@Test
	void aProgramsFileAndAMeetingsFileStayWhileAnUnattachedFileOfThePersonGoes() throws Exception {
		AppUser target = user(UserRole.MENTOR, "Mert Demir", UID);
		String email = target.getEmail();
		StoredDocument syllabus = document(target.getId(), null, DocumentKind.SYLLABUS, null);
		StoredDocument weeklyProgram = document(target.getId(), null, DocumentKind.WEEKLY_PROGRAM, null);
		StoredDocument meetingFile = document(target.getId(), null, DocumentKind.MEETING_FILE, UUID.randomUUID());
		StoredDocument loose = document(target.getId(), null, DocumentKind.OTHER, null);
		flushAndClear();

		delete(admin, target.getId(), email).andExpect(status().isOk());

		assertThat(entityManager.find(StoredDocument.class, syllabus.getId())).isNotNull();
		assertThat(entityManager.find(StoredDocument.class, weeklyProgram.getId())).isNotNull();
		assertThat(entityManager.find(StoredDocument.class, meetingFile.getId())).isNotNull();
		assertThat(entityManager.find(StoredDocument.class, loose.getId())).isNull();
		verify(objectStorage).delete(loose.getS3Key());
		verify(objectStorage, never()).delete(syllabus.getS3Key());
		verify(objectStorage, never()).delete(weeklyProgram.getS3Key());
		verify(objectStorage, never()).delete(meetingFile.getS3Key());
	}

	@Test
	void aMentorsProfileAndAStudentsInterestsGoWithTheirAccountsAndNobodyElses() throws Exception {
		AppUser mentor = user(UserRole.MENTOR, "Mert Demir", UID);
		String mentorEmail = mentor.getEmail();
		mentorProfile(mentor);
		AppUser otherMentor = user(UserRole.MENTOR, "Other Mentor", null);
		mentorProfile(otherMentor);
		AppUser student = user(UserRole.MENTEE, "Selin Arı", null);
		String studentEmail = student.getEmail();
		StudentInterest interest = new StudentInterest(student.getId());
		interest.setGoal("Erasmus ve staj");
		interest.setUpdatedAt(Instant.now());
		entityManager.persist(interest);
		flushAndClear();

		delete(admin, mentor.getId(), mentorEmail).andExpect(status().isOk());
		delete(admin, student.getId(), studentEmail).andExpect(status().isOk());

		assertThat(entityManager.find(MentorProfile.class, mentor.getId())).isNull();
		assertThat(languagesOf(mentor)).isZero();
		assertThat(entityManager.find(StudentInterest.class, student.getId())).isNull();
		assertThat(entityManager.find(MentorProfile.class, otherMentor.getId())).isNotNull();
		assertThat(languagesOf(otherMentor)).isEqualTo(1);
	}

	@Test
	void handledWarningsAboutThePersonGoAndTheirNameOnOthersIsCleared() throws Exception {
		AppUser gone = user(UserRole.MENTEE, "Selin Arı", UID);
		String email = gone.getEmail();
		com.dps.teknokent.entity.Program program = new com.dps.teknokent.entity.Program();
		program.setId(UUID.randomUUID());
		program.setName("Güz 2026");
		program.setCreatedBy(admin.getId());
		program.setCreatedAt(Instant.now());
		entityManager.persist(program);
		CoordinatorWarningHandled about = handled(program.getId(),
				UUID.randomUUID() + "/" + gone.getId() + "/" + UUID.randomUUID(), admin);
		CoordinatorWarningHandled by = handled(program.getId(), UUID.randomUUID().toString(), gone);
		flushAndClear();

		delete(admin, gone.getId(), email).andExpect(status().isOk());

		assertThat(entityManager.find(CoordinatorWarningHandled.class, about.getId())).isNull();
		assertThat(entityManager.find(CoordinatorWarningHandled.class, by.getId()).getHandledBy()).isNull();
	}

	private CoordinatorWarningHandled handled(UUID programId, String subjectKey, AppUser by) {
		CoordinatorWarningHandled mark = new CoordinatorWarningHandled(programId,
				CoordinatorWarningKind.UNANSWERED_MESSAGE, subjectKey);
		mark.setHandledBy(by.getId());
		mark.setHandledAt(Instant.now());
		entityManager.persist(mark);
		return mark;
	}

	// "Can" is a name and an everyday word: replacing it would rewrite sentences that are not about the person.
	@Test
	void aNameTooShortToTellFromOrdinaryWordsIsLeftInOtherPeoplesNotifications() throws Exception {
		AppUser target = user(UserRole.MENTOR, "Can", UID);
		String email = target.getEmail();
		AppUser reader = user(UserRole.MENTEE, "Other Person", null);
		Notification note = notificationService.create(reader, "Can sent a message", "Can you join on Monday?", null);
		flushAndClear();

		delete(admin, target.getId(), email).andExpect(status().isOk());

		Notification kept = entityManager.find(Notification.class, note.getId());
		assertThat(kept.getTitle()).isEqualTo("Can sent a message");
		assertThat(kept.getBody()).isEqualTo("Can you join on Monday?");
	}

	// Teams from before membership history was kept have no join dates; the oldest account leads then.
	@Test
	void aTeamWithoutRecordedJoinDatesPassesToItsOldestAccount() throws Exception {
		AppUser founder = user(UserRole.MENTEE, "Founder Person", UID);
		String email = founder.getEmail();
		AppUser newer = user(UserRole.MENTEE, "Ali Newer", null);
		AppUser older = user(UserRole.MENTEE, "Zeynep Older", null);
		Organization startup = organization("Old Startup", founder);
		for (AppUser member : List.of(founder, newer, older)) {
			member.setOrganization(startup);
			userRepository.saveAndFlush(member);
		}
		entityManager.createNativeQuery("update app_user set created_at = :then where id = :id")
				.setParameter("then", Instant.now().minus(400, ChronoUnit.DAYS))
				.setParameter("id", older.getId())
				.executeUpdate();
		flushAndClear();

		delete(admin, founder.getId(), email).andExpect(status().isOk());

		assertThat(entityManager.find(Organization.class, startup.getId()).getFounder().getId())
				.isEqualTo(older.getId());
		assertThat(count("select count(n) from Notification n where n.recipient.id = :id", older.getId()))
				.isEqualTo(1);
		assertThat(count("select count(n) from Notification n where n.recipient.id = :id", newer.getId())).isZero();
	}

	// ---------------------------------------------------------------- helpers

	private static PeerMeetingReport meetingReport(AppUser peerMentor, AppUser mentee) {
		PeerMeetingReport report = new PeerMeetingReport();
		report.setId(UUID.randomUUID());
		report.setMeetingId(UUID.randomUUID());
		report.setMentorId(peerMentor.getId());
		report.setMenteeId(mentee.getId());
		report.setDiscussion("Hedef şirket listesi çıkardık.");
		report.getTopics().add(PeerMeetingTopic.CV_PREPARATION);
		report.getSkills().add(PeerMentorSkill.ACTIVE_LISTENING);
		PeerMeetingReportAction action = new PeerMeetingReportAction();
		action.setId(UUID.randomUUID());
		action.setReport(report);
		action.setText("CV'yi yeniden yaz");
		action.setOwner(PeerActionOwner.MENTEE);
		report.getActions().add(action);
		report.setCreatedAt(Instant.now());
		report.setUpdatedAt(Instant.now());
		return report;
	}

	private static PeerActivity activity(AppUser peerMentor, AppUser mentee) {
		PeerActivity activity = new PeerActivity();
		activity.setId(UUID.randomUUID());
		activity.setMentorId(peerMentor.getId());
		activity.setActivityDate(LocalDate.of(2026, 11, 12));
		activity.setActivityType(PeerActivityType.MESSAGE_FOLLOW_UP);
		activity.setTitle("Mesajla takip");
		activity.setDurationMinutes(10);
		activity.setMenteeId(mentee == null ? null : mentee.getId());
		activity.setCreatedAt(Instant.now());
		return activity;
	}

	private static PeerMentorDocument peerEvidence(AppUser owner, PeerEvidenceType type) {
		PeerMentorDocument row = new PeerMentorDocument();
		row.setId(UUID.randomUUID());
		row.setUserId(owner.getId());
		row.setEvidenceType(type);
		row.setVisibility(PeerDocumentVisibility.PROFILE);
		row.setCreatedAt(Instant.now());
		return row;
	}

	private ResultActions delete(AppUser actor, UUID targetId, String confirmEmail) throws Exception {
		return mockMvc.perform(post("/api/admin/users/{id}/delete", targetId)
				.with(authentication(signedIn(actor)))
				.contentType(MediaType.APPLICATION_JSON)
				.content(body(confirmEmail)));
	}

	private static String body(String confirmEmail) {
		return "{\"confirmEmail\":\"" + confirmEmail + "\"}";
	}

	private static UsernamePasswordAuthenticationToken signedIn(AppUser user) {
		return new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "signed-in-uid"), null,
				List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name())));
	}

	private void makeEveryJobDue() {
		entityManager.createQuery("update UserDeletionCleanup c set c.nextAttemptAt = :past")
				.setParameter("past", Instant.now().minus(1, ChronoUnit.MINUTES))
				.executeUpdate();
		entityManager.clear();
	}

	private void assertUntouched(AppUser target) {
		entityManager.clear();
		AppUser row = userRepository.findById(target.getId()).orElseThrow();
		assertThat(row.getStatus()).isEqualTo(UserAccountStatus.APPROVED);
		assertThat(row.getFullName()).isEqualTo(target.getFullName());
		assertThat(row.getEmail()).isEqualTo(target.getEmail());
		assertThat(row.getFirebaseUid()).isEqualTo(target.getFirebaseUid());
		assertThat(auditRepository.findByDeletedUserId(target.getId())).isEmpty();
	}

	private long count(String jpql, UUID id) {
		return entityManager.createQuery(jpql, Long.class).setParameter("id", id).getSingleResult();
	}

	private void flushAndClear() {
		entityManager.flush();
		entityManager.clear();
	}

	private AppUser user(UserRole role, String fullName, String firebaseUid) {
		AppUser user = new AppUser();
		user.setFullName(fullName);
		user.setEmail(UUID.randomUUID() + "@deletion.test");
		user.setRole(role);
		user.setFirebaseUid(firebaseUid);
		return userRepository.saveAndFlush(user);
	}

	private Organization organization(String name, AppUser founder) {
		Organization organization = new Organization();
		organization.setName(name);
		organization.setFounder(founder);
		entityManager.persist(organization);
		return organization;
	}

	private void join(AppUser member, Organization organization) {
		join(member, organization, Instant.now().minus(1, ChronoUnit.DAYS));
	}

	private void join(AppUser member, Organization organization, Instant joinedAt) {
		member.setOrganization(organization);
		userRepository.saveAndFlush(member);
		TeamMembership membership = new TeamMembership();
		membership.setUserId(member.getId());
		membership.setOrganization(organization);
		membership.setJoinedAt(joinedAt);
		entityManager.persist(membership);
	}

	private void identity(AppUser user, String provider) {
		AppUserIdentity identity = new AppUserIdentity();
		identity.setUser(user);
		identity.setProvider(provider);
		identity.setPersistentId("persistent-" + user.getId());
		identity.setLinkedAt(Instant.now());
		identity.setLastLoginAt(Instant.now());
		entityManager.persist(identity);
	}

	private void draft(String firebaseUid) {
		OnboardingDraft draft = new OnboardingDraft();
		draft.setFirebaseUid(firebaseUid);
		draft.setKind("signup-wizard");
		draft.setStep("profile");
		draft.setPayload("{}");
		entityManager.persist(draft);
	}

	private DataProcessingConsent consent(UUID consenterUserId, String consenterFirebaseUid, UUID subjectUserId) {
		DataProcessingConsent consent = DataProcessingConsent.of(
				consenterUserId,
				consenterFirebaseUid,
				subjectUserId,
				ProcessingConsentPurpose.CV_PARSING,
				ProcessingConsentSource.PREVIEW_UPLOAD,
				"cv-parsing-2026-11-13",
				Instant.parse("2026-11-13T12:00:00Z"));
		entityManager.persist(consent);
		return consent;
	}

	private void feedback(AppUser author) {
		PlatformFeedback feedback = new PlatformFeedback();
		feedback.setAuthor(author);
		feedback.setKind(PlatformFeedbackKind.SUGGESTION);
		feedback.setSubject("A subject");
		feedback.setMessage("A message");
		feedback.setLanguage(AppLanguage.EN);
		entityManager.persist(feedback);
	}

	private StoredDocument document(UUID userId, UUID organizationId, DocumentKind kind, UUID meetingId) {
		StoredDocument document = new StoredDocument();
		document.setId(UUID.randomUUID());
		document.setUserId(userId);
		document.setOrganizationId(organizationId);
		document.setKind(kind);
		document.setOriginalFilename("file.pdf");
		document.setContentType("application/pdf");
		document.setSizeBytes(10);
		document.setS3Key("documents/" + userId + "/" + kind.value() + "/" + document.getId() + "-file.pdf");
		document.setCreatedAt(Instant.now());
		document.setMeetingId(meetingId);
		entityManager.persist(document);
		return document;
	}

	private MentorshipRequest request(AppUser requester, Organization organization, AppUser mentor,
			MentorshipRequestStatus status) {
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(requester);
		request.setOrganization(organization);
		request.setMentor(mentor);
		request.setRequestedForName(organization.getName());
		request.setSupportArea("Go to market");
		request.setSummary("We need help");
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(status);
		entityManager.persist(request);
		return request;
	}

	private MentorshipRequestMessage message(MentorshipRequest request, AppUser author, String body) {
		MentorshipRequestMessage message = new MentorshipRequestMessage();
		message.setRequest(request);
		message.setAuthor(author);
		message.setMessageType(MentorshipRequestMessageType.MENTOR_MESSAGE);
		message.setBody(body);
		entityManager.persist(message);
		return message;
	}

	private Meeting meeting(Organization organization, AppUser mentor, Instant at, MeetingStatus status) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(organization);
		meeting.setMentor(mentor);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(45);
		meeting.setStatus(status);
		entityManager.persist(meeting);
		return meeting;
	}

	private Mentorship mentorship(AppUser mentor, Organization organization) {
		Mentorship mentorship = new Mentorship();
		mentorship.setMentor(mentor);
		mentorship.setOrganization(organization);
		mentorship.setStatus(MentorshipStatus.ACTIVE);
		mentorship.setStartDate(LocalDate.now(MeetingSlotTimes.APP_ZONE).minusDays(10));
		entityManager.persist(mentorship);
		return mentorship;
	}

	private MeetingProposal proposal(Organization organization, AppUser mentor, MeetingProposalStatus status) {
		MeetingProposal proposal = new MeetingProposal();
		proposal.setId(UUID.randomUUID());
		proposal.setOrganization(organization);
		proposal.setMentor(mentor);
		proposal.setProposedBy(mentor.getId());
		proposal.setScheduledAt(Instant.now().plus(3, ChronoUnit.DAYS));
		proposal.setDurationMinutes(45);
		proposal.setStatus(status);
		entityManager.persist(proposal);
		return proposal;
	}

	private void mentorProfile(AppUser mentor) {
		MentorProfile profile = new MentorProfile();
		profile.setUser(mentor);
		profile.setInitials("MD");
		profile.setProfessionalTitle("Mentor");
		profile.setCompany("Teknokent");
		profile.setAvailabilityLabel("Mentorluğa açık");
		profile.setResponseTimeLabel("~48 saat");
		profile.setMeetingMode("Online");
		profile.setCommunicationPreference("Mesajlaşma");
		profile.setMentoringStyle("İşbirlikçi");
		profile.setFitLabel("Yüksek");
		profile.setExperienceLevel("10 yıl");
		profile.setSectorExperience("SaaS");
		profile.setStartupStages("MVP");
		profile.getLanguages().add(MentorLanguage.TURKISH);
		entityManager.persist(profile);
	}

	private long languagesOf(AppUser mentor) {
		return ((Number) entityManager.createNativeQuery("select count(*) from mentor_language where mentor_id = :id")
				.setParameter("id", mentor.getId())
				.getSingleResult()).longValue();
	}
}
