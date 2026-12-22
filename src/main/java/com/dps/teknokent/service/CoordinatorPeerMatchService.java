package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingProposalStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerSessionState;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.dto.responses.CoordinatorPeerMatchResponse;
import com.dps.teknokent.dto.responses.ProgramPeerSessionsResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingProposal;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.MeetingProposalRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.util.Texts;

/**
 * Akran eşleşmeleri (#168): the peer matches of the programs a coordinator runs, for their Mentorluklarım. A peer
 * match is a peer-mentoring request the mentor accepted; it never becomes a {@code Mentorship}, so the Mentorluklar
 * list does not hold it. Each match is listed under the program its request was made in, with every session booked on
 * it in the state the program report's Görüşmeler list gives it.
 */
@Service
public class CoordinatorPeerMatchService {

	/** Accepted, and the ones either side has ended since (only an accepted peer request can be ended). */
	private static final Set<MentorshipRequestStatus> MATCHED = EnumSet.of(MentorshipRequestStatus.ACCEPTED,
			MentorshipRequestStatus.CANCELLED);

	private final CoordinatorProgramService programService;
	private final ProgramFeatureAccess featureAccess;
	private final ProgramReportService programReportService;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MeetingRepository meetingRepository;
	private final MeetingProposalRepository meetingProposalRepository;
	private final SessionMinutes sessionMinutes;
	private final Clock clock;

	@Autowired
	public CoordinatorPeerMatchService(CoordinatorProgramService programService, ProgramFeatureAccess featureAccess,
			ProgramReportService programReportService, MentorshipRequestRepository mentorshipRequestRepository,
			MeetingRepository meetingRepository, MeetingProposalRepository meetingProposalRepository,
			SessionMinutes sessionMinutes) {
		this(programService, featureAccess, programReportService, mentorshipRequestRepository, meetingRepository,
				meetingProposalRepository, sessionMinutes, Clock.systemUTC());
	}

	CoordinatorPeerMatchService(CoordinatorProgramService programService, ProgramFeatureAccess featureAccess,
			ProgramReportService programReportService, MentorshipRequestRepository mentorshipRequestRepository,
			MeetingRepository meetingRepository, MeetingProposalRepository meetingProposalRepository,
			SessionMinutes sessionMinutes, Clock clock) {
		this.programService = programService;
		this.featureAccess = featureAccess;
		this.programReportService = programReportService;
		this.mentorshipRequestRepository = mentorshipRequestRepository;
		this.meetingRepository = meetingRepository;
		this.meetingProposalRepository = meetingProposalRepository;
		this.sessionMinutes = sessionMinutes;
		this.clock = clock;
	}

	/**
	 * The matches of one program, or of every running program whose peer mentoring the caller runs, in the order of
	 * {@link #rank}: within a group the next planned session soonest, then the latest activity first.
	 */
	@Transactional(readOnly = true)
	public List<CoordinatorPeerMatchResponse> list(UUID actorId, @Nullable UUID programId) {
		List<Program> scope = programId != null
				? List.of(programReportService.requireNamedReportReader(actorId, programId))
				: runningPeerPrograms(actorId);
		if (scope.isEmpty()) {
			return List.of();
		}
		List<MentorshipRequest> matches = mentorshipRequestRepository
				.findByProgramIdInAndStatusIn(scope.stream().map(Program::getId).toList(), MATCHED).stream()
				.filter(request -> PeerTopicCategory.fromText(request.getSupportArea()) != null)
				.toList();
		if (matches.isEmpty()) {
			return List.of();
		}
		List<UUID> matchIds = matches.stream().map(MentorshipRequest::getId).toList();
		List<Meeting> meetings = meetingRepository.findByMentorshipRequestIdIn(matchIds);
		ToIntFunction<Meeting> minutesOf = sessionMinutes.of(meetings);
		Map<UUID, List<Meeting>> sessions = meetings.stream()
				.collect(Collectors.groupingBy(meeting -> meeting.getMentorshipRequest().getId()));
		// A match has at most one pending proposal; the earliest wins should two ever coexist.
		Map<UUID, Instant> proposed = meetingProposalRepository
				.findByMentorshipRequestIdInAndStatus(matchIds, MeetingProposalStatus.PENDING).stream()
				.collect(Collectors.toMap(proposal -> proposal.getMentorshipRequest().getId(),
						MeetingProposal::getScheduledAt, (first, second) -> first.isBefore(second) ? first : second));
		Instant now = clock.instant();
		return matches.stream()
				.map(request -> row(request, sessions.getOrDefault(request.getId(), List.of()),
						proposed.get(request.getId()), minutesOf, now))
				.sorted(Comparator.comparingInt(CoordinatorPeerMatchService::rank)
						.thenComparing(CoordinatorPeerMatchService::nextPlanned,
								Comparator.nullsLast(Comparator.naturalOrder()))
						.thenComparing(CoordinatorPeerMatchService::latestActivity,
								Comparator.nullsLast(Comparator.reverseOrder()))
						.thenComparing(CoordinatorPeerMatchResponse::requestId))
				.toList();
	}

	/**
	 * Every program the caller runs that has not completed (as the Mentorluklar list scopes them) and whose peer
	 * mentoring is theirs. Anyone who is not a coordinator or an admin gets a 403, like the one-program path.
	 */
	private List<Program> runningPeerPrograms(UUID actorId) {
		AppUser actor;
		try {
			actor = programService.requireCoordinatorOrAdmin(actorId);
		} catch (InvalidRequestException refused) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.programReportForbidden"));
		}
		return programService.managedPrograms(actor).stream()
				.filter(program -> program.getStatus() != ProgramStatus.COMPLETED)
				.filter(program -> program.has(ProgramFeature.PEER_MENTORING)
						&& featureAccess.opens(actor, program, ProgramFeature.PEER_MENTORING))
				.toList();
	}

	private static CoordinatorPeerMatchResponse row(MentorshipRequest request, List<Meeting> meetings,
			@Nullable Instant proposedAt, ToIntFunction<Meeting> minutesOf, Instant now) {
		Program program = request.getProgram();
		return new CoordinatorPeerMatchResponse(
				request.getId(),
				program.getId(),
				program.getName(),
				person(request.getMentor()),
				person(request.getRequester()),
				PeerTopicCategory.fromText(request.getSupportArea()),
				PeerMeetingFormat.of(request.getMeetingMode()),
				request.getAcceptedAt(),
				request.getStatus() == MentorshipRequestStatus.CANCELLED,
				request.getCancelledAt(),
				request.getMatchedBy() != null,
				request.getStatus() == MentorshipRequestStatus.ACCEPTED && proposedAt != null && proposedAt.isAfter(now)
						? proposedAt
						: null,
				meetings.stream()
						.sorted(Comparator.comparing(Meeting::getScheduledAt).reversed()
								.thenComparing(Meeting::getId))
						.map(meeting -> new CoordinatorPeerMatchResponse.Session(
								meeting.getId(),
								meeting.getScheduledAt(),
								minutesOf.applyAsInt(meeting),
								ProgramPeerSessionService.stateOf(meeting, now)))
						.toList());
	}

	private static ProgramPeerSessionsResponse.Person person(AppUser user) {
		return new ProgramPeerSessionsResponse.Person(user.getId(), user.getFullName());
	}

	/**
	 * Ongoing matches with a session ahead first; then the ones with no session booked yet, which wait on someone to
	 * book; then the other ongoing ones; the ended ones last.
	 */
	private static int rank(CoordinatorPeerMatchResponse row) {
		if (row.ended()) {
			return 3;
		}
		if (nextPlanned(row) != null) {
			return 0;
		}
		return row.sessions().isEmpty() ? 1 : 2;
	}

	private static @Nullable Instant nextPlanned(CoordinatorPeerMatchResponse row) {
		return row.sessions().stream()
				.filter(session -> session.state() == PeerSessionState.PLANNED)
				.map(CoordinatorPeerMatchResponse.Session::scheduledAt)
				.min(Comparator.naturalOrder())
				.orElse(null);
	}

	/**
	 * When an ended match ended, since ending it cancels its sessions ahead and they keep their future times; for an
	 * ongoing one, the newest session's time, or when the match was made while it has none.
	 */
	private static @Nullable Instant latestActivity(CoordinatorPeerMatchResponse row) {
		if (row.ended() && row.endedAt() != null) {
			return row.endedAt();
		}
		return row.sessions().stream()
				.findFirst()
				.map(CoordinatorPeerMatchResponse.Session::scheduledAt)
				.orElse(row.matchedAt());
	}
}
