package com.dps.teknokent.service;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.PostProgramAnnouncementRequest;
import com.dps.teknokent.dto.responses.ProgramAnnouncementResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramAnnouncement;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.ProgramAnnouncementRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * "Duyurular": a coordinator posts to a whole program. Every team member and accepted mentor gets a notification,
 * and reads the announcements in a read-only thread in their Mesajlar. Newest first. An ODTÜ program also reaches its
 * students, who join it on their own account rather than as a team; an İŞKUR program has its own Genel Duyurular
 * channel instead, so its students have one place to read announcements (Trello #101).
 */
@Service
@RequiredArgsConstructor
public class ProgramAnnouncementService {

	private static final int PREVIEW_LENGTH = 140;
	/** The error code of a post to an İŞKUR program, for the frontend to branch on. */
	public static final String ISKUR_CHANNEL_CODE = "ANNOUNCEMENT_VIA_ISKUR_CHANNEL";
	/** The student workspace's Mesajlar, opened on the program's Duyurular thread. */
	private static final String STUDENT_MESSAGES = "/student/messages?announcements=";

	private final CoordinatorProgramService programService;
	private final ProgramAnnouncementRepository announcementRepository;
	private final ProgramRepository programRepository;
	private final ProgramStartupRepository programStartupRepository;
	private final ProgramMentorRepository programMentorRepository;
	private final AppUserRepository appUserRepository;
	private final NotificationService notificationService;

	@Transactional
	public ProgramAnnouncementResponse post(UUID actorId, UUID programId, PostProgramAnnouncementRequest request) {
		Program program = programService.requireManagedProgram(actorId, programId);
		if (program.has(ProgramFeature.ISKUR)) {
			throw new ConflictException(Texts.forRequest("error.announcementViaIskurChannel"), ISKUR_CHANNEL_CODE);
		}
		ProgramAnnouncement announcement = new ProgramAnnouncement();
		announcement.setId(UUID.randomUUID());
		announcement.setProgramId(programId);
		announcement.setAuthorId(actorId);
		announcement.setBody(request.body().strip());
		ProgramAnnouncement saved = announcementRepository.saveAndFlush(announcement);

		Audience audience = audience(program, true);
		String preview = preview(saved.getBody());
		// One notification per person and screen: a student who is also a peer mentor hears about it once, while a
		// startup member who also mentors the program keeps both links, as before.
		String studentHref = STUDENT_MESSAGES + programId;
		boolean odtu = isOdtu(program);
		Map<String, Recipient> recipients = new LinkedHashMap<>();
		audience.members().forEach(member -> add(recipients, member, "/messages", odtu ? studentHref : null));
		audience.students().forEach(student -> add(recipients, student, studentHref, studentHref));
		audience.mentors().forEach(mentor -> add(recipients, mentor, "/mentor-dashboard/messages",
				odtu ? studentHref : null));
		for (Recipient recipient : recipients.values()) {
			notificationService.create(recipient.user(), NotificationCategory.GENERAL,
					Texts.get(recipient.user(), "notification.announcement.title", program.getName()), preview,
					recipient.href());
		}
		return response(saved, program, nameOf(actorId), audience);
	}

	@Transactional(readOnly = true)
	public List<ProgramAnnouncementResponse> coordinatorList(UUID actorId, UUID programId) {
		Program program = programService.requireManagedProgram(actorId, programId);
		return responses(announcementRepository.findByProgramIdOrderByCreatedAtDesc(programId),
				Map.of(programId, program));
	}

	/**
	 * The announcements of every program the viewer's team is in, that they mentor in, or that they study in (an ODTÜ
	 * program without İŞKUR).
	 */
	@Transactional(readOnly = true)
	public List<ProgramAnnouncementResponse> mine(UUID actorId) {
		AppUser actor = appUserRepository.findById(actorId)
				.orElseThrow(() -> new ResourceNotFoundException("User not found: " + actorId));
		Set<UUID> byRole = new LinkedHashSet<>();
		if (actor.has(UserRole.MENTOR)) {
			programMentorRepository.findByMentorIdAndStatusOrderByCreatedAtDesc(actorId, ProgramMentorStatus.ACCEPTED)
					.forEach(row -> byRole.add(row.getProgramId()));
		}
		if (actor.getOrganization() != null) {
			programStartupRepository.findByOrganizationIdOrderByCreatedAtAsc(actor.getOrganization().getId())
					.forEach(row -> byRole.add(row.getProgramId()));
		}
		Set<UUID> programIds = new LinkedHashSet<>(byRole);
		if (actor.has(UserRole.MENTEE) && actor.getProgramId() != null) {
			programIds.add(actor.getProgramId());
		}
		if (programIds.isEmpty()) {
			return List.of();
		}
		Map<UUID, Program> programs = programRepository.findAllById(List.copyOf(programIds)).stream()
				// As only its student, someone reads a program's announcements when it reaches students.
				.filter(program -> byRole.contains(program.getId()) || reachesStudents(program))
				.collect(Collectors.toMap(Program::getId, Function.identity()));
		if (programs.isEmpty()) {
			return List.of();
		}
		return responses(announcementRepository.findByProgramIdInOrderByCreatedAtDesc(programs.keySet()), programs);
	}

	private List<ProgramAnnouncementResponse> responses(List<ProgramAnnouncement> announcements,
			Map<UUID, Program> programs) {
		Map<UUID, Audience> audiences = new HashMap<>();
		Map<UUID, String> authors = appUserRepository
				.findAllById(announcements.stream().map(ProgramAnnouncement::getAuthorId).distinct().toList()).stream()
				.collect(Collectors.toMap(AppUser::getId, AppUser::getFullName));
		return announcements.stream().map(announcement -> {
			Program program = programs.get(announcement.getProgramId());
			Audience audience = program == null ? Audience.NONE
					: audiences.computeIfAbsent(program.getId(), id -> audience(program, false));
			return response(announcement, program, authors.get(announcement.getAuthorId()), audience);
		}).toList();
	}

	/** Who the program reaches; {@code listStudents} loads its students, else they are only counted. */
	private Audience audience(Program program, boolean listStudents) {
		UUID programId = program.getId();
		Set<UUID> organizationIds = programStartupRepository.findByProgramIdOrderByCreatedAtAsc(programId).stream()
				.map(ProgramStartup::getOrganizationId)
				.collect(Collectors.toSet());
		List<AppUser> members = organizationIds.stream()
				.flatMap(id -> appUserRepository.findByOrganizationIdOrderByFullNameAsc(id).stream())
				.filter(user -> user.has(UserRole.MENTEE))
				.toList();
		List<UUID> mentorIds = programMentorRepository.findByProgramIdOrderByCreatedAtAsc(programId).stream()
				.filter(row -> row.getStatus() == ProgramMentorStatus.ACCEPTED)
				.map(ProgramMentor::getMentorId)
				.toList();
		List<AppUser> students = List.of();
		long studentCount = 0;
		if (reachesStudents(program)) {
			if (listStudents) {
				students = appUserRepository.findByProgramIdAndPermissionAndStatusOrderByCreatedAtAsc(programId,
						UserRole.MENTEE, UserAccountStatus.APPROVED);
				studentCount = students.size();
			} else {
				studentCount = appUserRepository.countByProgramIdAndPermissionAndStatus(programId, UserRole.MENTEE,
						UserAccountStatus.APPROVED);
			}
		}
		return new Audience(organizationIds.size(), members, students, Math.toIntExact(studentCount),
				appUserRepository.findAllById(mentorIds));
	}

	/**
	 * Adds {@code user} once per screen. An ODTÜ program's student (MENTEE), a peer mentor among them, reads it in
	 * their
	 * own workspace ({@code studentHref}); anyone else keeps {@code href}.
	 */
	private static void add(Map<String, Recipient> recipients, AppUser user, String href,
			@Nullable String studentHref) {
		String target = studentHref != null && user.has(UserRole.MENTEE) ? studentHref : href;
		recipients.putIfAbsent(user.getId() + " " + target, new Recipient(user, target));
	}

	/** An ODTÜ program runs at least one ODTÜ feature; a startup mentoring program runs none. */
	private static boolean isOdtu(Program program) {
		return !program.features().isEmpty();
	}

	/** An ODTÜ program's students get its announcements, except in İŞKUR, where Genel Duyurular reaches them. */
	private static boolean reachesStudents(Program program) {
		return isOdtu(program) && !program.has(ProgramFeature.ISKUR);
	}

	private @Nullable String nameOf(UUID userId) {
		return appUserRepository.findById(userId).map(AppUser::getFullName).orElse(null);
	}

	private static String preview(String body) {
		return body.length() <= PREVIEW_LENGTH ? body : body.substring(0, PREVIEW_LENGTH - 1) + "…";
	}

	private static ProgramAnnouncementResponse response(
			ProgramAnnouncement announcement, @Nullable Program program, @Nullable String authorName,
			Audience audience) {
		return new ProgramAnnouncementResponse(
				announcement.getId(),
				announcement.getProgramId(),
				program == null ? null : program.getName(),
				authorName,
				announcement.getBody(),
				announcement.getCreatedAt(),
				audience.teamCount(),
				audience.studentCount(),
				audience.mentors().size());
	}

	private record Audience(int teamCount, List<AppUser> members, List<AppUser> students, int studentCount,
			List<AppUser> mentors) {

		static final Audience NONE = new Audience(0, List.of(), List.of(), 0, List.of());
	}

	private record Recipient(AppUser user, String href) {
	}
}
