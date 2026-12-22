package com.dps.teknokent.service;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.CoordinatorConversationCounterpart;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.SendCoordinatorMessageRequest;
import com.dps.teknokent.dto.requests.StartCoordinatorConversationRequest;
import com.dps.teknokent.dto.responses.CoordinatorConversationResponse;
import com.dps.teknokent.dto.responses.CoordinatorMessageResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.CoordinatorConversation;
import com.dps.teknokent.entity.CoordinatorMessage;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.CoordinatorConversationRepository;
import com.dps.teknokent.repository.CoordinatorMessageRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.util.ProgramCoordination;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * Conversations between a program's coordinator and one team or one mentor of that program. The coordinator
 * side is the program's creator (or an admin); the other side is that team's members or that mentor.
 */
@Service
@RequiredArgsConstructor
public class CoordinatorConversationService {

	private static final int PREVIEW_LENGTH = 200;

	private final DomainLookupService domainLookupService;
	private final CoordinatorConversationRepository conversationRepository;
	private final CoordinatorMessageRepository messageRepository;
	private final ProgramRepository programRepository;
	private final ProgramCoordinatorRepository programCoordinatorRepository;
	private final ProgramStartupRepository programStartupRepository;
	private final ProgramMentorRepository programMentorRepository;
	private final OrganizationRepository organizationRepository;
	private final AppUserRepository appUserRepository;
	private final NotificationService notificationService;
	private final MessageMailService messageMailService;
	private final ProgramFeatureAccess featureAccess;
	private final PersonalTeamService personalTeamService;
	private final IskurUnitScope unitScope;

	enum Side {
		COORDINATOR,
		COUNTERPART
	}

	@Transactional(readOnly = true)
	public List<CoordinatorConversationResponse> list(UUID actorId) {
		AppUser actor = domainLookupService.requireUser(actorId);
		List<CoordinatorConversation> conversations;
		if (actor.has(UserRole.ADMIN)) {
			conversations = conversationRepository.findAll();
		} else if (actor.has(UserRole.COORDINATOR)) {
			List<Program> programs = ProgramCoordination.programsOf(
					actor.getId(), programRepository, programCoordinatorRepository);
			conversations = programs.isEmpty() ? List.of()
					: readable(actor, programs, conversationRepository.findByProgramIdIn(
							programs.stream().map(Program::getId).toList()));
		} else {
			// Both sides for an account that mentors and is also on a team.
			Map<UUID, CoordinatorConversation> own = new LinkedHashMap<>();
			if (actor.has(UserRole.MENTOR)) {
				conversationRepository.findByMentorId(actor.getId())
						.forEach(conversation -> own.put(conversation.getId(), conversation));
			}
			if (actor.has(UserRole.MENTEE) && actor.getOrganization() != null) {
				conversationRepository.findByOrganizationId(actor.getOrganization().getId())
						.forEach(conversation -> own.putIfAbsent(conversation.getId(), conversation));
			}
			conversations = List.copyOf(own.values());
		}

		Side side = actor.has(UserRole.ADMIN) || actor.has(UserRole.COORDINATOR)
				? Side.COORDINATOR
				: Side.COUNTERPART;
		return toResponses(conversations, side);
	}

	/** The threads of the caller's programs they may also open, by the rule of {@link #opens}, in a few reads. */
	private List<CoordinatorConversation> readable(AppUser actor, List<Program> programs,
			List<CoordinatorConversation> conversations) {
		Set<UUID> everyThread = new HashSet<>();
		Map<UUID, Predicate<UUID>> ownStudents = new HashMap<>();
		for (Program program : programs) {
			if (featureAccess.opens(actor, program, ProgramFeature.PEER_MENTORING)) {
				everyThread.add(program.getId());
			} else if (featureAccess.opens(actor, program, ProgramFeature.ISKUR)) {
				ownStudents.put(program.getId(), unitScope.studentsOf(actor.getId(), program.getId()));
			}
		}
		Map<UUID, UUID> studentByTeam = ownStudents.isEmpty() ? Map.of()
				: studentsByTeam(conversations.stream()
						.filter(conversation -> ownStudents.containsKey(conversation.getProgramId()))
						.map(CoordinatorConversation::getOrganizationId).filter(Objects::nonNull)
						.collect(Collectors.toSet()));
		return conversations.stream()
				.filter(conversation -> {
					if (everyThread.contains(conversation.getProgramId())
							|| actor.getId().equals(conversation.getMentorId())) {
						return true;
					}
					Predicate<UUID> own = ownStudents.get(conversation.getProgramId());
					UUID studentId = conversation.getOrganizationId() == null ? null
							: studentByTeam.get(conversation.getOrganizationId());
					return own != null && studentId != null && own.test(studentId);
				})
				.toList();
	}

	@Transactional
	public CoordinatorConversationResponse start(UUID actorId, StartCoordinatorConversationRequest request) {
		AppUser actor = domainLookupService.requireUser(actorId);
		Program program = programRepository.findById(request.programId())
				.orElseThrow(() -> new ResourceNotFoundException("Program not found: " + request.programId()));
		UUID studentId = request.studentId();
		if (!coordinates(actor, program, studentId)) {
			throw new InvalidRequestException("Only the program coordinator can start a conversation.");
		}
		int chosen = (request.organizationId() == null ? 0 : 1) + (request.mentorId() == null ? 0 : 1)
				+ (studentId == null ? 0 : 1);
		if (chosen != 1) {
			throw new InvalidRequestException("Choose either a team or a mentor, or a student.");
		}
		CoordinatorConversation conversation;
		if (studentId != null) {
			Organization team = studentTeam(program, studentId);
			// A student's startup team thread is the team's, peer-mentoring work like any team thread.
			if (!team.isPersonal() && !coordinates(actor, program, null)) {
				throw new InvalidRequestException("Only the program coordinator can start a conversation.");
			}
			UUID organizationId = team.getId();
			conversation = conversationRepository.findByProgramIdAndOrganizationId(program.getId(), organizationId)
					.orElseGet(() -> newConversation(program.getId(), organizationId, null));
		} else if (request.organizationId() != null) {
			if (programStartupRepository.findByProgramIdAndOrganizationId(program.getId(), request.organizationId())
					.isEmpty()) {
				throw new InvalidRequestException("This team is not in the program.");
			}
			conversation = conversationRepository
					.findByProgramIdAndOrganizationId(program.getId(), request.organizationId())
					.orElseGet(() -> newConversation(program.getId(), request.organizationId(), null));
		} else {
			if (programMentorRepository.findByProgramIdAndMentorId(program.getId(), request.mentorId()).isEmpty()) {
				throw new InvalidRequestException("This mentor is not in the program.");
			}
			conversation = conversationRepository.findByProgramIdAndMentorId(program.getId(), request.mentorId())
					.orElseGet(() -> newConversation(program.getId(), null, request.mentorId()));
		}
		return toResponses(List.of(conversation), Side.COORDINATOR).getFirst();
	}

	/**
	 * The team a coordinator writes to a student of the program through (the warnings' "Mesaj gönder", 21 Dec): the
	 * student's personal team, made now if they have none yet, or their team when it is in the program.
	 */
	private Organization studentTeam(Program program, UUID studentId) {
		AppUser student = appUserRepository.findById(studentId)
				.filter(user -> program.getId().equals(user.getProgramId()) && user.has(UserRole.MENTEE)
						&& user.getStatus() == UserAccountStatus.APPROVED)
				.orElseThrow(() -> new InvalidRequestException("This student is not in the program."));
		Organization team = personalTeamService.ensureFor(student);
		if (!team.isPersonal()
				&& programStartupRepository.findByProgramIdAndOrganizationId(program.getId(), team.getId()).isEmpty()) {
			throw new InvalidRequestException("This student is not in the program.");
		}
		return team;
	}

	@Transactional
	public List<CoordinatorMessageResponse> messages(UUID actorId, UUID conversationId) {
		AppUser actor = domainLookupService.requireUser(actorId);
		CoordinatorConversation conversation = requireConversation(conversationId);
		Side side = requireSide(actor, conversation);
		markRead(conversation, side, Instant.now());
		List<CoordinatorMessage> messages = messageRepository.findByConversationIdOrderByCreatedAtAsc(conversationId);
		Map<UUID, AppUser> senders = appUserRepository
				.findAllById(messages.stream().map(CoordinatorMessage::getSenderId).filter(id -> id != null)
						.collect(Collectors.toSet()))
				.stream()
				.collect(Collectors.toMap(AppUser::getId, Function.identity()));
		return messages.stream()
				.map(message -> toMessage(message, senders.get(message.getSenderId()), actor.getId()))
				.toList();
	}

	@Transactional
	public CoordinatorMessageResponse send(UUID actorId, UUID conversationId, SendCoordinatorMessageRequest request) {
		AppUser actor = domainLookupService.requireUser(actorId);
		CoordinatorConversation conversation = requireConversation(conversationId);
		Side side = requireSide(actor, conversation);
		Instant now = Instant.now();
		Instant recipientReadAt = side == Side.COUNTERPART ? conversation.getCoordinatorReadAt()
				: conversation.getCounterpartReadAt();
		boolean shouldMail = !messageRepository.existsByConversationIdAndSenderIdIsNotNullAndCreatedAtAfter(
				conversationId, MessageMailService.unreadCutoff(recipientReadAt, now));
		String body = request.body().trim();
		CoordinatorMessage message = new CoordinatorMessage();
		message.setId(UUID.randomUUID());
		message.setConversationId(conversationId);
		message.setSenderId(actor.getId());
		message.setBody(body);
		message.setCreatedAt(now);
		messageRepository.save(message);
		conversation.setLastMessageAt(now);
		conversation.setLastMessagePreview(body.length() > PREVIEW_LENGTH ? body.substring(0, PREVIEW_LENGTH) : body);
		markRead(conversation, side, now);
		notifyOtherSide(conversation, side, actor, shouldMail);
		return toMessage(message, actor, actor.getId());
	}

	private void notifyOtherSide(CoordinatorConversation conversation, Side senderSide, AppUser sender,
			boolean shouldMail) {
		if (senderSide == Side.COUNTERPART) {
			String path = "/coordinator/messages?conversation=" + conversation.getId();
			UUID studentId = studentOf(conversation);
			programRepository.findById(conversation.getProgramId())
					.map(program -> toTell(program, studentId))
					.orElse(List.of())
					.forEach(coordinator -> {
						notificationService.create(
								coordinator,
								NotificationCategory.MESSAGE,
								Texts.get(coordinator, "notification.newMessage.title"),
								Texts.get(coordinator, "notification.newMessage.body", sender.getFullName()),
								path);
						if (shouldMail && !coordinator.getId().equals(sender.getId())) {
							messageMailService.sendNewMessage(coordinator, sender.getFullName(), path);
						}
					});
			return;
		}
		String thread = "?conversation=" + conversation.getId();
		if (conversation.getMentorId() != null) {
			String path = "/mentor-dashboard/messages" + thread;
			appUserRepository.findById(conversation.getMentorId())
					.ifPresent(mentor -> {
						notificationService.create(
								mentor, NotificationCategory.MESSAGE,
								Texts.get(mentor, "notification.coordinatorMessage.title"),
								Texts.get(mentor, "notification.coordinatorMessage.body", sender.getFullName()),
								path);
						if (shouldMail && !mentor.getId().equals(sender.getId())) {
							messageMailService.sendNewMessage(mentor, sender.getFullName(), path);
						}
					});
			return;
		}
		String path = "/messages" + thread;
		for (AppUser member : appUserRepository
				.findByOrganizationIdOrderByFullNameAsc(conversation.getOrganizationId())) {
			notificationService.create(member, NotificationCategory.MESSAGE,
					Texts.get(member, "notification.coordinatorMessage.title"),
					Texts.get(member, "notification.coordinatorMessage.body", sender.getFullName()),
					path);
			if (shouldMail && !member.getId().equals(sender.getId())) {
				messageMailService.sendNewMessage(member, sender.getFullName(), path);
			}
		}
	}

	private CoordinatorConversation newConversation(UUID programId, @Nullable UUID organizationId,
			@Nullable UUID mentorId) {
		CoordinatorConversation conversation = new CoordinatorConversation();
		conversation.setId(UUID.randomUUID());
		conversation.setProgramId(programId);
		conversation.setOrganizationId(organizationId);
		conversation.setMentorId(mentorId);
		conversation.setCreatedAt(Instant.now());
		return conversationRepository.save(conversation);
	}

	private CoordinatorConversation requireConversation(UUID conversationId) {
		return conversationRepository.findById(conversationId)
				.orElseThrow(() -> new ResourceNotFoundException("Conversation not found: " + conversationId));
	}

	private Side requireSide(AppUser actor, CoordinatorConversation conversation) {
		Program program = programRepository.findById(conversation.getProgramId())
				.orElseThrow(() -> new ResourceNotFoundException("Program not found: " + conversation.getProgramId()));
		if (coordinates(actor, program, studentOf(conversation))) {
			return Side.COORDINATOR;
		}
		if (actor.getId().equals(conversation.getMentorId())) {
			return Side.COUNTERPART;
		}
		if (conversation.getOrganizationId() != null && actor.getOrganization() != null
				&& conversation.getOrganizationId().equals(actor.getOrganization().getId())) {
			return Side.COUNTERPART;
		}
		throw new InvalidRequestException("You are not part of this conversation.");
	}

	/**
	 * Coordinator ↔ mentor and coordinator ↔ team conversations are peer-mentoring work in a semester; a thread with
	 * one student (their personal team) is also İŞKUR's, whose warnings write to interns and leaders, for the
	 * coordinator whose unit oversees the student.
	 */
	private boolean coordinates(AppUser actor, Program program, @Nullable UUID studentId) {
		return actor.has(UserRole.ADMIN)
				|| (actor.has(UserRole.COORDINATOR)
						&& ProgramCoordination.coordinates(program, actor.getId(), programCoordinatorRepository)
						&& opens(actor, program, studentId));
	}

	/** Which threads a coordinator of the program may open: {@code studentId} as {@link #studentOf} answers it. */
	private boolean opens(AppUser coordinator, Program program, @Nullable UUID studentId) {
		return featureAccess.opens(coordinator, program, ProgramFeature.PEER_MENTORING)
				|| (studentId != null && featureAccess.opens(coordinator, program, ProgramFeature.ISKUR)
						&& unitScope.studentsOf(coordinator.getId(), program.getId()).test(studentId));
	}

	/**
	 * Who hears of a reply: those who run the program and may open the thread. When none of them may (an admin's
	 * semester whose coordinators hold only İŞKUR, a mentor's reply), its admin creator, who can.
	 */
	private List<AppUser> toTell(Program program, @Nullable UUID studentId) {
		List<AppUser> readers = ProgramCoordination.runners(program, programCoordinatorRepository, appUserRepository)
				.stream()
				.filter(runner -> runner.has(UserRole.ADMIN) || opens(runner, program, studentId))
				.toList();
		return readers.isEmpty()
				? appUserRepository.findById(program.getCreatedBy()).filter(creator -> creator.has(UserRole.ADMIN))
						.stream().toList()
				: readers;
	}

	/** The student a personal-team thread is with, or null for a mentor's or a startup team's thread. */
	private @Nullable UUID studentOf(CoordinatorConversation conversation) {
		UUID organizationId = conversation.getOrganizationId();
		return organizationId == null ? null : studentsByTeam(Set.of(organizationId)).get(organizationId);
	}

	/** The one student of each personal team among {@code organizationIds}; a team someone joined is left out. */
	private Map<UUID, UUID> studentsByTeam(Set<UUID> organizationIds) {
		Set<UUID> personal = organizationRepository.findAllById(organizationIds).stream()
				.filter(Organization::isPersonal).map(Organization::getId).collect(Collectors.toSet());
		if (personal.isEmpty()) {
			return Map.of();
		}
		return appUserRepository.findByOrganizationIdInOrderByFullNameAsc(personal).stream()
				.collect(Collectors.groupingBy(member -> member.getOrganization().getId()))
				.entrySet().stream()
				.filter(team -> team.getValue().size() == 1)
				.collect(Collectors.toMap(Map.Entry::getKey, team -> team.getValue().getFirst().getId()));
	}

	private static void markRead(CoordinatorConversation conversation, Side side, Instant at) {
		if (side == Side.COORDINATOR) {
			conversation.setCoordinatorReadAt(at);
		} else {
			conversation.setCounterpartReadAt(at);
		}
	}

	private static boolean unread(CoordinatorConversation conversation, Side side) {
		Instant readAt = side == Side.COORDINATOR ? conversation.getCoordinatorReadAt()
				: conversation.getCounterpartReadAt();
		return conversation.getLastMessageAt() != null
				&& (readAt == null || conversation.getLastMessageAt().isAfter(readAt));
	}

	// Sending marks the sender's side read, so everything after a side's mark came from the other side.
	private long unreadCount(CoordinatorConversation conversation, Side side) {
		if (!unread(conversation, side)) {
			return 0;
		}
		Instant readAt = side == Side.COORDINATOR ? conversation.getCoordinatorReadAt()
				: conversation.getCounterpartReadAt();
		return readAt == null
				? messageRepository.countByConversationId(conversation.getId())
				: messageRepository.countByConversationIdAndCreatedAtAfter(conversation.getId(), readAt);
	}

	private List<CoordinatorConversationResponse> toResponses(List<CoordinatorConversation> conversations, Side side) {
		if (conversations.isEmpty()) {
			return List.of();
		}
		Map<UUID, Program> programs = programRepository
				.findAllById(
						conversations.stream().map(CoordinatorConversation::getProgramId).collect(Collectors.toSet()))
				.stream()
				.collect(Collectors.toMap(Program::getId, Function.identity()));
		Map<UUID, List<AppUser>> runners = ProgramCoordination.runners(
				programs.values(), programCoordinatorRepository, appUserRepository);
		Set<UUID> userIds = new HashSet<>();
		conversations.stream().map(CoordinatorConversation::getMentorId).filter(id -> id != null).forEach(userIds::add);
		Map<UUID, AppUser> users = appUserRepository.findAllById(userIds).stream()
				.collect(Collectors.toMap(AppUser::getId, Function.identity()));
		Map<UUID, Organization> organizations = organizationRepository
				.findAllById(conversations.stream().map(CoordinatorConversation::getOrganizationId)
						.filter(id -> id != null).collect(Collectors.toSet()))
				.stream()
				.collect(Collectors.toMap(Organization::getId, Function.identity()));
		return conversations.stream()
				.sorted(Comparator.comparing(
						(CoordinatorConversation conversation) -> conversation.getLastMessageAt() == null
								? conversation.getCreatedAt()
								: conversation.getLastMessageAt())
						.reversed())
				.map(conversation -> {
					Program program = programs.get(conversation.getProgramId());
					List<AppUser> running = program == null ? List.of()
							: runners.getOrDefault(program.getId(), List.of());
					AppUser coordinator = running.isEmpty() ? null : running.get(0);
					boolean team = conversation.getOrganizationId() != null;
					UUID counterpartId = team ? conversation.getOrganizationId() : conversation.getMentorId();
					String counterpartName = team
							? nameOf(organizations.get(counterpartId))
							: nameOf(users.get(counterpartId));
					return new CoordinatorConversationResponse(
							conversation.getId(),
							conversation.getProgramId(),
							program == null ? null : program.getName(),
							team ? CoordinatorConversationCounterpart.TEAM : CoordinatorConversationCounterpart.MENTOR,
							counterpartId,
							counterpartName,
							coordinator == null ? (program == null ? null : program.getCreatedBy())
									: coordinator.getId(),
							coordinator == null ? null : coordinator.getFullName(),
							conversation.getLastMessagePreview(),
							conversation.getLastMessageAt(),
							unread(conversation, side),
							unreadCount(conversation, side),
							side == Side.COORDINATOR
									? conversation.getCounterpartReadAt()
									: conversation.getCoordinatorReadAt());
				})
				.toList();
	}

	private static String nameOf(@Nullable Organization organization) {
		return organization == null ? Texts.forRequest("label.team") : organization.getName();
	}

	private static String nameOf(@Nullable AppUser user) {
		return user == null ? "Mentor" : user.getFullName();
	}

	private static CoordinatorMessageResponse toMessage(CoordinatorMessage message, @Nullable AppUser sender,
			UUID actorId) {
		return new CoordinatorMessageResponse(
				message.getId(),
				message.getSenderId(),
				sender == null ? null : sender.getFullName(),
				actorId.equals(message.getSenderId()),
				message.getBody(),
				message.getCreatedAt());
	}
}
