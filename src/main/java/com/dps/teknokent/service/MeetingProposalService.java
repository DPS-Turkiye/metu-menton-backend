package com.dps.teknokent.service;

import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingProposalStatus;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateMeetingRequest;
import com.dps.teknokent.dto.requests.DeclineMeetingProposalRequest;
import com.dps.teknokent.dto.requests.ProposeMeetingRequest;
import com.dps.teknokent.dto.requests.RescheduleMeetingRequest;
import com.dps.teknokent.dto.responses.MeetingProposalResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingProposal;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingProposalRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.service.CoordinatorMentorshipService.Scoped;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * Item 9: a coordinator proposes a meeting time for a mentorship. The mentor and the team lead each accept it;
 * once both have, it becomes a normal meeting (or moves the meeting it replaces). One decline closes it.
 * A mentor or a team member can also propose a new time for one of their meetings: their side counts as
 * accepted, and the other side confirms.
 */
@Service
@RequiredArgsConstructor
public class MeetingProposalService {

	private static final Set<MentorshipStatus> OPEN = EnumSet.of(MentorshipStatus.PLANNED, MentorshipStatus.ACTIVE);
	private static final String MENTOR_HOME = "/mentor-dashboard";
	private static final String TEAM_HOME = "/dashboard";

	private final CoordinatorMentorshipService coordinatorMentorshipService;
	private final CoordinatorProgramService programService;
	private final MeetingProposalRepository proposalRepository;
	private final MeetingRepository meetingRepository;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MeetingService meetingService;
	private final AppUserRepository appUserRepository;
	private final ProgramRepository programRepository;
	private final NotificationService notificationService;
	private final ProgramFeatureAccess featureAccess;
	private final PeerMeetingProposalService peerMeetingProposalService;

	private enum Side {
		MENTOR,
		TEAM
	}

	@Transactional
	public MeetingProposalResponse propose(UUID actorId, UUID mentorshipId, ProposeMeetingRequest request) {
		Scoped scoped = coordinatorMentorshipService.requireManagedMentorship(actorId, mentorshipId);
		Mentorship mentorship = scoped.mentorship();
		if (!OPEN.contains(mentorship.getStatus())) {
			throw new InvalidRequestException(Texts.forRequest("error.proposalNotAllowed"));
		}
		if (!request.scheduledAt().isAfter(Instant.now())) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingInPast"));
		}
		if (proposalRepository.existsByMentorshipIdAndStatus(mentorship.getId(), MeetingProposalStatus.PENDING)) {
			throw new ConflictException(Texts.forRequest("error.mentorshipHasPendingProposal"));
		}
		if (request.replacesMeetingId() != null) {
			Meeting replaced = meetingRepository.findById(request.replacesMeetingId())
					.orElseThrow(
							() -> new ResourceNotFoundException("Meeting not found: " + request.replacesMeetingId()));
			if (!samePair(replaced, mentorship) || replaced.getStatus() != MeetingStatus.SCHEDULED) {
				throw new InvalidRequestException(Texts.forRequest("error.rescheduleOnlyPlanned"));
			}
			RecordingConsentGate.refuseMoveWhileRecording(replaced);
			meetingService.requireTranscriptBotSlot(replaced, request.scheduledAt(), request.durationMinutes());
		}

		MeetingProposal proposal = new MeetingProposal();
		proposal.setId(UUID.randomUUID());
		proposal.setMentorship(mentorship);
		proposal.setProgramId(scoped.program().getId());
		proposal.setOrganization(mentorship.getOrganization());
		proposal.setMentor(mentorship.getMentor());
		proposal.setProposedBy(actorId);
		proposal.setScheduledAt(request.scheduledAt());
		proposal.setDurationMinutes(request.durationMinutes());
		proposal.setAgenda(TextUtils.normalizeOptional(request.agenda()));
		proposal.setReplacesMeetingId(request.replacesMeetingId());
		proposal.setStatus(MeetingProposalStatus.PENDING);
		MeetingProposal saved = proposalRepository.save(proposal);

		String titleKey = request.replacesMeetingId() == null
				? "notification.proposalFromCoordinator.title"
				: "notification.newTimeFromCoordinator.title";
		notifyUnanswered(saved, titleKey, "notification.proposalPleaseConfirm.body", pairLine(saved),
				saved.getScheduledAt());
		return response(saved, scoped.program(), null);
	}

	/** "Yeni saat öner" from the mentor or a team member: the proposer's side has already said yes. */
	@Transactional
	public MeetingProposalResponse proposeReschedule(UUID actorId, UUID meetingId, RescheduleMeetingRequest request) {
		AppUser actor = requireUser(actorId);
		Meeting meeting = meetingRepository.findById(meetingId)
				.orElseThrow(() -> new ResourceNotFoundException("Meeting not found: " + meetingId));
		if (meeting.getStatus() != MeetingStatus.SCHEDULED || meeting.getOrganization() == null
				|| meeting.getMentor() == null) {
			throw new InvalidRequestException(Texts.forRequest("error.newTimeOnlyPlanned"));
		}
		boolean mentorSide = meeting.getMentor().getId().equals(actorId);
		boolean teamSide = actor.has(UserRole.MENTEE) && actor.getOrganization() != null
				&& actor.getOrganization().getId().equals(meeting.getOrganization().getId());
		if (!mentorSide && !teamSide) {
			throw new InvalidRequestException(Texts.forRequest("error.newTimeOnlyParticipants"));
		}
		requireNotLogged(meeting);
		if (!request.scheduledAt().isAfter(Instant.now())) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingInPast"));
		}
		if (proposalRepository.existsByReplacesMeetingIdAndStatus(meetingId, MeetingProposalStatus.PENDING)) {
			throw new ConflictException(Texts.forRequest("error.meetingHasPendingProposal"));
		}
		RecordingConsentGate.refuseMoveWhileRecording(meeting);
		meetingService.requireTranscriptBotSlot(meeting, request.scheduledAt(),
				request.durationMinutes() == null ? meeting.getDurationMinutes() : request.durationMinutes());

		Instant now = Instant.now();
		MeetingProposal proposal = new MeetingProposal();
		proposal.setId(UUID.randomUUID());
		proposal.setOrganization(meeting.getOrganization());
		proposal.setMentor(meeting.getMentor());
		proposal.setProposedBy(actorId);
		proposal.setScheduledAt(request.scheduledAt());
		proposal.setDurationMinutes(request.durationMinutes() == null
				? meeting.getDurationMinutes()
				: request.durationMinutes());
		proposal.setAgenda(TextUtils.normalizeOptional(meeting.getAgenda()));
		proposal.setReplacesMeetingId(meetingId);
		proposal.setStatus(MeetingProposalStatus.PENDING);
		if (mentorSide) {
			proposal.setMentorAcceptedAt(now);
		} else {
			proposal.setTeamAcceptedAt(now);
			proposal.setTeamResponderId(actorId);
		}
		MeetingProposal saved = proposalRepository.save(proposal);

		notifyUnanswered(saved, "notification.newTimeProposed.title", "notification.proposalPleaseConfirm.body",
				pairLine(saved), saved.getScheduledAt(), actor.getFullName());
		return response(saved, null, actor);
	}

	/** The coordinator's view: one mentorship's proposals, or every proposal in their programs. Newest first. */
	@Transactional(readOnly = true)
	public List<MeetingProposalResponse> coordinatorList(UUID actorId, UUID programId, UUID mentorshipId) {
		if (mentorshipId != null) {
			Scoped scoped = coordinatorMentorshipService.requireManagedMentorship(actorId, mentorshipId);
			return proposalRepository.findByMentorshipIdOrderByCreatedAtDesc(mentorshipId).stream()
					.map(proposal -> response(proposal, scoped.program(), null))
					.toList();
		}
		AppUser actor = programService.requireCoordinatorOrAdmin(actorId);
		Map<UUID, Program> scope = programService.scopeOf(actorId, programService.managedPrograms(actor), programId)
				.stream()
				.filter(program -> featureAccess.opens(actor, program, ProgramFeature.PEER_MENTORING))
				.collect(Collectors.toMap(Program::getId, Function.identity(), (first, second) -> first));
		if (scope.isEmpty()) {
			return List.of();
		}
		// A peer match's time is the two students' to answer; Akran eşleşmeleri shows it, not this list.
		return proposalRepository.findByProgramIdInOrderByCreatedAtDesc(scope.keySet()).stream()
				.filter(proposal -> proposal.getMentorshipRequest() == null)
				.map(proposal -> response(proposal, scope.get(proposal.getProgramId()), null))
				.toList();
	}

	/** The mentor's or the team's open proposals, soonest first. */
	@Transactional(readOnly = true)
	public List<MeetingProposalResponse> mine(UUID actorId) {
		AppUser actor = requireUser(actorId);
		// An account on both sides (a student who mentors and is mentored) sees both, soonest first.
		Map<UUID, MeetingProposal> open = new LinkedHashMap<>();
		if (actor.has(UserRole.MENTOR)) {
			proposalRepository.findByStatusAndMentorIdOrderByScheduledAtAsc(MeetingProposalStatus.PENDING, actorId)
					.forEach(proposal -> open.put(proposal.getId(), proposal));
		}
		if (actor.getOrganization() != null) {
			// A teammate's peer match is theirs alone, not the team's.
			proposalRepository.findByStatusAndOrganizationIdOrderByScheduledAtAsc(
					MeetingProposalStatus.PENDING, actor.getOrganization().getId())
					.stream()
					.filter(proposal -> proposal.getMentorshipRequest() == null)
					.forEach(proposal -> open.putIfAbsent(proposal.getId(), proposal));
		}
		// The student's own peer matches, found by them rather than by the team they were on when matched.
		proposalRepository.findByStatusAndMentorshipRequestRequesterIdOrderByScheduledAtAsc(
				MeetingProposalStatus.PENDING, actorId)
				.forEach(proposal -> open.putIfAbsent(proposal.getId(), proposal));
		List<MeetingProposal> proposals = open.values().stream()
				.sorted(Comparator.comparing(MeetingProposal::getScheduledAt))
				.toList();
		Map<UUID, Program> programs = programRepository
				.findAllById(proposals.stream().map(MeetingProposal::getProgramId).filter(java.util.Objects::nonNull)
						.distinct().toList())
				.stream()
				.collect(Collectors.toMap(Program::getId, Function.identity()));
		return proposals.stream()
				.map(proposal -> response(proposal, programs.get(proposal.getProgramId()), actor))
				.toList();
	}

	@Transactional
	public MeetingProposalResponse accept(UUID actorId, UUID proposalId) {
		peerMeetingProposalService.lockMatchOf(proposalId);
		AppUser actor = requireUser(actorId);
		MeetingProposal proposal = requirePending(proposalId);
		Side side = requireSide(actor, proposal);
		Instant now = Instant.now();
		if (side == Side.MENTOR && proposal.getMentorAcceptedAt() == null) {
			proposal.setMentorAcceptedAt(now);
		}
		if (side == Side.TEAM && proposal.getTeamAcceptedAt() == null) {
			proposal.setTeamAcceptedAt(now);
			proposal.setTeamResponderId(actorId);
		}
		if (proposal.getMentorAcceptedAt() != null && proposal.getTeamAcceptedAt() != null) {
			confirm(proposal);
		}
		MeetingProposal saved = proposalRepository.save(proposal);
		return response(saved, programOf(saved), actor);
	}

	@Transactional
	public MeetingProposalResponse decline(UUID actorId, UUID proposalId, DeclineMeetingProposalRequest request) {
		peerMeetingProposalService.lockMatchOf(proposalId);
		AppUser actor = requireUser(actorId);
		MeetingProposal proposal = requirePending(proposalId);
		requireSide(actor, proposal);
		proposal.setStatus(MeetingProposalStatus.DECLINED);
		proposal.setDeclinedBy(actorId);
		proposal.setDeclineReason(TextUtils.normalizeOptional(request.reason()));
		MeetingProposal saved = proposalRepository.save(proposal);
		if (saved.getMentorshipRequest() != null) {
			peerMeetingProposalService.tellDeclined(saved, actor);
			return response(saved, programOf(saved), actor);
		}

		String reason = saved.getDeclineReason() == null ? "" : ": " + saved.getDeclineReason();
		notifyProposer(saved, "notification.proposalDeclined.title", "notification.proposalDeclined.body",
				actor.getFullName(), pairLine(saved), saved.getScheduledAt(), reason);
		return response(saved, programOf(saved), actor);
	}

	@Transactional
	public void withdraw(UUID actorId, UUID proposalId) {
		MeetingProposal proposal = requireManagedPending(actorId, proposalId);
		proposal.setStatus(MeetingProposalStatus.WITHDRAWN);
		proposalRepository.save(proposal);
	}

	/**
	 * A held session in an İŞKUR day its mentor already sent stays where it is. The answer says no more than that it
	 * is not a planned meeting, as the mentee may be the one asking.
	 */
	private void requireNotLogged(Meeting meeting) {
		if (meetingService.isLoggedDayLocked(meeting)) {
			throw new ConflictException(Texts.forRequest("error.newTimeOnlyPlanned"));
		}
	}

	private static boolean isPeerSession(Meeting meeting) {
		MentorshipRequest request = meeting.getMentorshipRequest();
		return request != null && PeerTopicCategory.fromText(request.getSupportArea()) != null;
	}

	/** "Hatırlat": nudges whoever has not answered yet. */
	@Transactional
	public void remind(UUID actorId, UUID proposalId) {
		MeetingProposal proposal = requireManagedPending(actorId, proposalId);
		proposal.setRemindedAt(Instant.now());
		proposalRepository.save(proposal);
		notifyUnanswered(proposal, "notification.proposalWaiting.title", "notification.proposalWaiting.body",
				pairLine(proposal), proposal.getScheduledAt());
	}

	/**
	 * Both sides said yes: move the replaced meeting if it is still planned, otherwise book a new one. A peer match's
	 * proposal books its session on the match.
	 */
	private void confirm(MeetingProposal proposal) {
		if (proposal.getMentorshipRequest() != null) {
			proposal.setMeetingId(peerMeetingProposalService.book(proposal));
			proposal.setStatus(MeetingProposalStatus.CONFIRMED);
			peerMeetingProposalService.tellConfirmed(proposal);
			return;
		}
		if (proposal.getReplacesMeetingId() != null) {
			// Locked before it is read: a bot sent or a recording deleted meanwhile must not be written over. Its
			// request
			// first, as moving it later makes V156's trigger lock the request after this row otherwise.
			meetingRepository.findMentorshipRequestIdById(proposal.getReplacesMeetingId())
					.ifPresent(mentorshipRequestRepository::findForUpdate);
			meetingRepository.findForUpdate(proposal.getReplacesMeetingId());
		}
		Meeting original = proposal.getReplacesMeetingId() == null
				? null
				: meetingRepository.findById(proposal.getReplacesMeetingId()).orElse(null);
		// A late yes would put a peer session into a day already over, which its mentor may have sent as İŞKUR work.
		if (original != null && isPeerSession(original) && !proposal.getScheduledAt().isAfter(Instant.now())) {
			throw new ConflictException(Texts.forRequest("error.meetingInPast"));
		}
		Meeting replaced = original != null && original.getStatus() == MeetingStatus.SCHEDULED ? original : null;
		if (replaced != null) {
			requireNotLogged(replaced);
			// Checked again here: the bot may have gone in or the slot filled up while the proposal waited for answers.
			RecordingConsentGate.refuseMoveWhileRecording(replaced);
			meetingService.requireTranscriptBotSlot(replaced, proposal.getScheduledAt(), proposal.getDurationMinutes());
			// ponytail: moves only this meeting, not guest copies in a shared room; add roommates if group reschedules
			// matter.
			replaced.moveTo(proposal.getScheduledAt(), proposal.getDurationMinutes());
			replaced.setReminderSentAt(null);
			meetingRepository.save(replaced);
			proposal.setMeetingId(replaced.getId());
		} else {
			String agenda = proposal.getAgenda() == null ? "Mentorluk görüşmesi" : proposal.getAgenda();
			proposal.setMeetingId(meetingService.createSettled(new CreateMeetingRequest(
					proposal.getOrganization().getId(),
					proposal.getMentor().getId(),
					proposal.getScheduledAt(),
					proposal.getDurationMinutes(),
					agenda,
					null,
					null,
					null,
					MeetingStatus.SCHEDULED,
					false,
					List.of())).id());
		}
		proposal.setStatus(MeetingProposalStatus.CONFIRMED);

		String bodyKey = "notification.proposalConfirmed.body";
		Object[] args = { pairLine(proposal), proposal.getScheduledAt() };
		notifyProposer(proposal, "notification.proposalConfirmed.title", bodyKey, args);
		if (!proposal.getMentor().getId().equals(proposal.getProposedBy())) {
			notify(proposal.getMentor(), "notification.proposalConfirmed.title", bodyKey, args,
					"/mentor-dashboard/calendar");
		}
		if (replaced != null) {
			for (AppUser member : members(proposal.getOrganization())) {
				notify(member, "notification.meetingMoved.title", bodyKey, args, "/mentorships?tab=active");
			}
		}
	}

	private void notifyUnanswered(MeetingProposal proposal, String titleKey, String bodyKey, Object... args) {
		if (proposal.getMentorAcceptedAt() == null) {
			notify(proposal.getMentor(), titleKey, bodyKey, args, MENTOR_HOME);
		}
		if (proposal.getTeamAcceptedAt() == null) {
			for (AppUser responder : teamResponders(proposal)) {
				notify(responder, titleKey, bodyKey, args, TEAM_HOME);
			}
		}
	}

	/** The coordinator lands on the mentorship's drawer; a mentor or a team member on their own page. */
	private void notifyProposer(MeetingProposal proposal, String titleKey, String bodyKey, Object... args) {
		appUserRepository.findById(proposal.getProposedBy())
				.ifPresent(proposer -> notify(proposer, titleKey, bodyKey, args, proposerLink(proposal, proposer)));
	}

	/** Title and body are written in the reader's language, from the same arguments. */
	private void notify(AppUser reader, String titleKey, String bodyKey, Object[] args, String href) {
		notificationService.create(reader, NotificationCategory.MEETING_CHANGE, Texts.get(reader, titleKey, args),
				Texts.get(reader, bodyKey, args), href);
	}

	private static String proposerLink(MeetingProposal proposal, AppUser proposer) {
		if (proposal.getMentorship() != null
				&& (proposer.has(UserRole.COORDINATOR) || proposer.has(UserRole.ADMIN))) {
			return "/coordinator/mentorships?mentorship=" + proposal.getMentorship().getId();
		}
		boolean mentorSide = proposal.getMentor() != null && proposal.getMentor().getId().equals(proposer.getId());
		return mentorSide ? "/mentor-dashboard/calendar" : TEAM_HOME;
	}

	private @Nullable Program programOf(MeetingProposal proposal) {
		return proposal.getProgramId() == null ? null
				: programRepository.findById(proposal.getProgramId()).orElse(null);
	}

	/**
	 * A peer match's student answers for themselves, whatever team they are on; otherwise the team lead answers for
	 * the team, and a team without a lead lets any member answer.
	 */
	private List<AppUser> teamResponders(MeetingProposal proposal) {
		MentorshipRequest match = proposal.getMentorshipRequest();
		return match != null ? List.of(match.getRequester()) : teamResponders(proposal.getOrganization());
	}

	private List<AppUser> teamResponders(Organization organization) {
		AppUser founder = organization.getFounder();
		return founder != null ? List.of(founder) : members(organization);
	}

	private List<AppUser> members(Organization organization) {
		return appUserRepository.findByOrganizationIdOrderByFullNameAsc(organization.getId()).stream()
				.filter(user -> user.has(UserRole.MENTEE))
				.toList();
	}

	private @Nullable Side sideOf(AppUser actor, MeetingProposal proposal) {
		if (proposal.getMentor().getId().equals(actor.getId())) {
			return Side.MENTOR;
		}
		boolean responder = teamResponders(proposal).stream()
				.anyMatch(user -> user.getId().equals(actor.getId()));
		return responder ? Side.TEAM : null;
	}

	private Side requireSide(AppUser actor, MeetingProposal proposal) {
		Side side = sideOf(actor, proposal);
		if (side == null) {
			throw new InvalidRequestException(Texts.forRequest("error.proposalAnswerOnlyParticipants"));
		}
		return side;
	}

	private MeetingProposal requirePending(UUID proposalId) {
		MeetingProposal proposal = proposalRepository.findById(proposalId)
				.orElseThrow(() -> new ResourceNotFoundException("Meeting proposal not found: " + proposalId));
		if (!proposal.isPending()) {
			throw new ConflictException(Texts.forRequest("error.proposalNotPending"));
		}
		return proposal;
	}

	private MeetingProposal requireManagedPending(UUID actorId, UUID proposalId) {
		MeetingProposal proposal = requirePending(proposalId);
		if (proposal.getMentorship() == null) {
			throw new InvalidRequestException(Texts.forRequest("error.proposalNotProgram"));
		}
		coordinatorMentorshipService.requireManagedMentorship(actorId, proposal.getMentorship().getId());
		return proposal;
	}

	private AppUser requireUser(UUID actorId) {
		return appUserRepository.findById(actorId)
				.orElseThrow(() -> new ResourceNotFoundException("User not found: " + actorId));
	}

	private static boolean samePair(Meeting meeting, Mentorship mentorship) {
		return meeting.getOrganization() != null
				&& meeting.getOrganization().getId().equals(mentorship.getOrganization().getId())
				&& meeting.getMentor() != null
				&& meeting.getMentor().getId().equals(mentorship.getMentor().getId());
	}

	private static String pairLine(MeetingProposal proposal) {
		return proposal.getMentor().getFullName() + " ↔ " + proposal.getOrganization().getName();
	}

	private MeetingProposalResponse response(MeetingProposal proposal, @Nullable Program program,
			@Nullable AppUser viewer) {
		Side side = viewer == null ? null : sideOf(viewer, proposal);
		boolean canRespond = proposal.isPending()
				&& ((side == Side.MENTOR && proposal.getMentorAcceptedAt() == null)
						|| (side == Side.TEAM && proposal.getTeamAcceptedAt() == null));
		return new MeetingProposalResponse(
				proposal.getId(),
				proposal.getMentorship() == null ? null : proposal.getMentorship().getId(),
				proposal.getMentorshipRequest() == null ? null : proposal.getMentorshipRequest().getId(),
				proposal.getProgramId(),
				program == null ? null : program.getName(),
				proposal.getMentor().getId(),
				proposal.getMentor().getFullName(),
				proposal.getOrganization().getId(),
				proposal.getOrganization().getName(),
				proposal.getMentorshipRequest() == null ? null
						: proposal.getMentorshipRequest().getRequester().getFullName(),
				nameOf(proposal.getProposedBy()),
				proposal.getScheduledAt(),
				proposal.getDurationMinutes(),
				proposal.getAgenda(),
				proposal.getReplacesMeetingId(),
				proposal.getStatus(),
				proposal.getMentorAcceptedAt(),
				proposal.getTeamAcceptedAt(),
				nameOf(proposal.getTeamResponderId()),
				nameOf(proposal.getDeclinedBy()),
				proposal.getDeclineReason(),
				proposal.getMeetingId(),
				proposal.getRemindedAt(),
				proposal.getCreatedAt(),
				canRespond);
	}

	private @Nullable String nameOf(@Nullable UUID userId) {
		return userId == null ? null : appUserRepository.findById(userId).map(AppUser::getFullName).orElse(null);
	}
}
