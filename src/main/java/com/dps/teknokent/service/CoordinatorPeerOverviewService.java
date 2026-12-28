package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.CoordinatorAgendaKind;
import com.dps.teknokent.domain.IskurTaskStatus;
import com.dps.teknokent.domain.IskurTeamChangeStatus;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.PeerReportStatus;
import com.dps.teknokent.domain.PeerSessionState;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.dto.responses.CoordinatorOverviewResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.PeerMeetingReport;
import com.dps.teknokent.entity.PeerWeeklyReport;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurTaskRepository;
import com.dps.teknokent.repository.IskurTeamChangeRequestRepository;
import com.dps.teknokent.repository.IskurWorkDayRepository;
import com.dps.teknokent.repository.IskurWorkWeekRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.PeerMeetingReportRepository;
import com.dps.teknokent.repository.PeerWeeklyReportRepository;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * The coordinator home's peer-mentoring side (Hocam, 15 Dec): what its cards, its week and its actions count for a
 * program that runs Akran Mentörlüğü. There a match is a peer request the mentor accepted; it never becomes a team's
 * {@code Mentorship}, and its sessions sit on the mentee's own team, so the startup side of the home sees none of it.
 * Only running programs whose peer mentoring (or İŞKUR, for its own counts) the caller runs are read; a startup
 * program has neither feature and adds nothing here.
 */
@Service
@RequiredArgsConstructor
public class CoordinatorPeerOverviewService {

	/** "İki hafta üst üste görüşme yoksa": a match with no session for this long, and none ahead, is stale. */
	static final int STALE_DAYS = 14;
	/** Figma 7.5: the meeting report is due within 48 hours of the session. */
	static final Duration REPORT_DUE_AFTER = Duration.ofDays(2);
	/** A match still without a session this many days after its acceptance needs a nudge. */
	static final int UNSCHEDULED_AFTER_DAYS = 3;
	/** A request its mentor has not answered for longer than this is a slow reply, as on the startup side. */
	static final int SLOW_REPLY_DAYS = 3;
	/** An objection to a leader's decision counts for this long; the coordinator has no way to close one. */
	static final int OBJECTION_DAYS = 14;

	/** Open requests, the accepted matches, and the ones ended since: their past sessions still owe reports. */
	private static final Set<MentorshipRequestStatus> REQUESTS = EnumSet.of(MentorshipRequestStatus.ACCEPTED,
			MentorshipRequestStatus.CANCELLED, MentorshipRequestStatus.PENDING);
	/** Sessions that took place: started, not cancelled, and not marked as a no-show. */
	private static final Set<PeerSessionState> TOOK_PLACE = EnumSet.of(PeerSessionState.HELD,
			PeerSessionState.UNMARKED);

	private final ProgramFeatureAccess featureAccess;
	private final MentorshipRequestRepository requestRepository;
	private final MeetingRepository meetingRepository;
	private final PeerMeetingReportRepository meetingReportRepository;
	private final PeerWeeklyReportRepository weeklyReportRepository;
	private final IskurTaskRepository taskRepository;
	private final IskurTeamChangeRequestRepository teamChangeRepository;
	private final IskurWorkWeekRepository workWeekRepository;
	private final IskurWorkDayRepository workDayRepository;
	private final AppUserRepository userRepository;
	private final PeerReportStatuses statuses;
	private final PeerReportCalendar calendar;

	/**
	 * The peer numbers of a scope. {@code mentees} and {@code mentors} are the people of the active matches;
	 * {@code slowMentors} the mentors holding a request unanswered; the agenda covers the window asked for.
	 * {@code flaggedReports} is the part of {@code needsCoordinator} that are reports asking for support;
	 * {@code staleMatches} lists the stale ones, each waiting since its last session (or its acceptance).
	 * {@code waitingMentees} are the students with a request open and no active match.
	 */
	public record Overview(
			int activeMatches,
			Set<UUID> mentees,
			Set<UUID> mentors,
			int stale,
			int overdue,
			int needsCoordinator,
			Set<UUID> slowMentors,
			CoordinatorOverviewResponse.@Nullable NextMeeting nextSession,
			List<CoordinatorOverviewResponse.AgendaItem> agenda,
			List<CoordinatorOverviewResponse.ReportToReview> reportsToReview,
			List<CoordinatorOverviewResponse.PeerWait> unscheduledMatches,
			List<CoordinatorOverviewResponse.PeerWait> waitingRequests,
			int flaggedReports,
			@Nullable Instant firstMatchedAt,
			List<CoordinatorOverviewResponse.PeerWait> staleMatches,
			Set<UUID> waitingMentees) {

		static final Overview NONE = new Overview(0, Set.of(), Set.of(), 0, 0, 0, Set.of(), null, List.of(), List.of(),
				List.of(), List.of(), 0, null, List.of(), Set.of());

		/**
		 * The matches still without a session that are not also stale: a match that never met for two weeks is both,
		 * so stale, these and the rest split the active matches.
		 */
		public int unscheduledNotStale() {
			Set<UUID> stale = staleMatches.stream()
					.map(CoordinatorOverviewResponse.PeerWait::requestId)
					.collect(Collectors.toSet());
			return (int) unscheduledMatches.stream().filter(match -> !stale.contains(match.requestId())).count();
		}
	}

	/** The peer side of {@code scope} for {@code actor}, with the agenda of [{@code from}, {@code to}). */
	@Transactional(readOnly = true)
	public Overview of(AppUser actor, List<Program> scope, Instant now, Instant from, Instant to) {
		List<Program> peer = runningWith(actor, scope, ProgramFeature.PEER_MENTORING);
		List<Program> iskur = runningWith(actor, scope, ProgramFeature.ISKUR);
		if (peer.isEmpty() && iskur.isEmpty()) {
			return Overview.NONE;
		}
		Set<UUID> peerIds = ids(peer, Program::getId);
		Set<UUID> iskurIds = ids(iskur, Program::getId);
		List<MentorshipRequest> requests = peerIds.isEmpty()
				? List.of()
				: requestRepository.findByProgramIdInAndStatusIn(peerIds, REQUESTS).stream()
						.filter(request -> PeerTopicCategory.fromText(request.getSupportArea()) != null)
						.toList();
		List<MentorshipRequest> matches = requests.stream()
				.filter(request -> request.getStatus() != MentorshipRequestStatus.PENDING)
				.toList();
		List<MentorshipRequest> active = matches.stream()
				.filter(request -> request.getStatus() == MentorshipRequestStatus.ACCEPTED)
				.toList();
		Map<UUID, List<Meeting>> sessions = matches.isEmpty()
				? Map.of()
				: meetingRepository.findByMentorshipRequestIdIn(ids(matches, MentorshipRequest::getId)).stream()
						.filter(meeting -> meeting.getScheduledAt() != null)
						.collect(Collectors.groupingBy(meeting -> meeting.getMentorshipRequest().getId()));

		record Stale(MentorshipRequest match, Instant since) {
		}
		List<Stale> staleMatches = new ArrayList<>();
		for (MentorshipRequest match : active) {
			Instant since = staleSince(match, sessions.getOrDefault(match.getId(), List.of()), now);
			if (since != null) {
				staleMatches.add(new Stale(match, since));
			}
		}
		staleMatches.sort(Comparator.comparing(Stale::since));
		int stale = staleMatches.size();
		int overdue = lateMeetingReports(sessions, now) + (iskurIds.isEmpty()
				? 0
				: (int) taskRepository.countByProgramIdInAndStatusAndDueDateBefore(iskurIds, IskurTaskStatus.OPEN,
						calendar.dateOf(now)));
		int flagged = flaggedReports(peerIds);
		Instant objectedSince = now.minus(OBJECTION_DAYS, ChronoUnit.DAYS);
		int needsCoordinator = flagged + (iskurIds.isEmpty()
				? 0
				: (int) (teamChangeRepository.countByProgramIdInAndStatus(iskurIds, IskurTeamChangeStatus.PENDING)
						+ workWeekRepository.countByProgramIdInAndObjectedAtAfter(iskurIds, objectedSince)
						+ workDayRepository.countObjectedAfter(iskurIds, objectedSince)));
		Instant slowBefore = now.minus(SLOW_REPLY_DAYS, ChronoUnit.DAYS);
		List<MentorshipRequest> waiting = requests.stream()
				.filter(request -> request.getStatus() == MentorshipRequestStatus.PENDING
						&& request.getCreatedAt() != null && request.getCreatedAt().isBefore(slowBefore))
				.sorted(Comparator.comparing(MentorshipRequest::getCreatedAt))
				.toList();
		Instant unscheduledBefore = now.minus(UNSCHEDULED_AFTER_DAYS, ChronoUnit.DAYS);
		List<MentorshipRequest> unscheduled = active.stream()
				.filter(match -> sessions.getOrDefault(match.getId(), List.of()).stream()
						.allMatch(meeting -> meeting.getStatus() == MeetingStatus.CANCELLED))
				.filter(match -> !matchedAt(match).isAfter(unscheduledBefore))
				.sorted(Comparator.comparing(CoordinatorPeerOverviewService::matchedAt))
				.toList();

		List<Meeting> ahead = active.stream()
				.flatMap(match -> sessions.getOrDefault(match.getId(), List.of()).stream())
				.filter(meeting -> meeting.getStatus() == MeetingStatus.SCHEDULED)
				.sorted(Comparator.comparing(Meeting::getScheduledAt).thenComparing(Meeting::getId))
				.toList();
		List<CoordinatorOverviewResponse.AgendaItem> agenda = new ArrayList<>();
		for (Meeting meeting : ahead) {
			if (!meeting.getScheduledAt().isBefore(from) && meeting.getScheduledAt().isBefore(to)) {
				agenda.add(new CoordinatorOverviewResponse.AgendaItem(CoordinatorAgendaKind.MEETING,
						Texts.forRequest("label.peerSession"), pair(meeting.getMentorshipRequest()),
						meeting.getScheduledAt(), false));
			}
		}
		agenda.addAll(reportDeadlines(peer, from, to));

		return new Overview(
				active.size(),
				active.stream().map(match -> match.getRequester().getId()).collect(Collectors.toSet()),
				active.stream().map(match -> match.getMentor().getId()).collect(Collectors.toSet()),
				stale,
				overdue,
				needsCoordinator,
				waiting.stream().map(request -> request.getMentor().getId()).collect(Collectors.toSet()),
				nextSession(ahead, sessions, now),
				agenda,
				reportsToReview(actor, peer, now),
				unscheduled.stream().map(match -> wait(match, matchedAt(match), now)).toList(),
				waiting.stream().map(request -> wait(request, request.getCreatedAt(), now)).toList(),
				flagged,
				active.stream().map(CoordinatorPeerOverviewService::matchedAt).min(Comparator.naturalOrder())
						.orElse(null),
				staleMatches.stream().map(entry -> wait(entry.match(), entry.since(), now)).toList(),
				waitingMentees(requests, active));
	}

	/** A peer session for the Takvim: its match, the program it runs in, and its number within the match. */
	public record PlacedSession(Meeting meeting, MentorshipRequest match, Program program, int sequence) {
	}

	/**
	 * The peer sessions of {@code scope} that start in [{@code from}, {@code to}) and were not cancelled, also those of
	 * a match ended since, in time order.
	 */
	@Transactional(readOnly = true)
	public List<PlacedSession> sessions(AppUser actor, List<Program> scope, Instant from, Instant to) {
		Map<UUID, Program> peer = runningWith(actor, scope, ProgramFeature.PEER_MENTORING).stream()
				.collect(Collectors.toMap(Program::getId, Function.identity()));
		if (peer.isEmpty()) {
			return List.of();
		}
		List<MentorshipRequest> matches = requestRepository
				.findByProgramIdInAndStatusIn(peer.keySet(), EnumSet.of(MentorshipRequestStatus.ACCEPTED,
						MentorshipRequestStatus.CANCELLED))
				.stream()
				.filter(request -> PeerTopicCategory.fromText(request.getSupportArea()) != null)
				.toList();
		if (matches.isEmpty()) {
			return List.of();
		}
		Map<UUID, List<Meeting>> held = meetingRepository
				.findByMentorshipRequestIdIn(ids(matches, MentorshipRequest::getId))
				.stream()
				.filter(meeting -> meeting.getScheduledAt() != null && meeting.getStatus() != MeetingStatus.CANCELLED)
				.sorted(Comparator.comparing(Meeting::getScheduledAt).thenComparing(Meeting::getId))
				.collect(Collectors.groupingBy(meeting -> meeting.getMentorshipRequest().getId()));
		List<PlacedSession> placed = new ArrayList<>();
		for (MentorshipRequest match : matches) {
			List<Meeting> sessions = held.getOrDefault(match.getId(), List.of());
			for (int index = 0; index < sessions.size(); index++) {
				Meeting meeting = sessions.get(index);
				if (!meeting.getScheduledAt().isBefore(from) && meeting.getScheduledAt().isBefore(to)) {
					// The request was found by its program id, so the program is one of these.
					Program program = Objects.requireNonNull(peer.get(match.getProgram().getId()));
					placed.add(new PlacedSession(meeting, match, program, index + 1));
				}
			}
		}
		placed.sort(Comparator.comparing((PlacedSession session) -> session.meeting().getScheduledAt())
				.thenComparing(session -> session.meeting().getId()));
		return placed;
	}

	/** The weekly reports' next due time at or after {@code now}: the Monday 23:59 the agenda also shows. */
	public Instant nextReportDue(Instant now) {
		for (LocalDate day = calendar.dateOf(now);; day = day.plusDays(1)) {
			if (calendar.weekStartOf(day).equals(day) && !dueOn(day).isBefore(now)) {
				return dueOn(day);
			}
		}
	}

	/** On the Monday {@code monday}, the last minute to send the week before's reports. */
	private Instant dueOn(LocalDate monday) {
		return calendar.weeklyDeadline(monday.minusDays(7)).minus(1, ChronoUnit.MINUTES);
	}

	private static Set<UUID> waitingMentees(List<MentorshipRequest> requests, List<MentorshipRequest> active) {
		Set<UUID> matched = active.stream().map(match -> match.getRequester().getId()).collect(Collectors.toSet());
		return requests.stream()
				.filter(request -> request.getStatus() == MentorshipRequestStatus.PENDING)
				.map(request -> request.getRequester().getId())
				.filter(id -> !matched.contains(id))
				.collect(Collectors.toSet());
	}

	/** The running programs of {@code scope} with {@code feature} on that the caller runs it in. */
	private List<Program> runningWith(AppUser actor, List<Program> scope, ProgramFeature feature) {
		return scope.stream()
				.filter(program -> program.getStatus() == ProgramStatus.ACTIVE && program.has(feature)
						&& featureAccess.of(actor, program).contains(feature))
				.toList();
	}

	/** No session ahead, and none took place in the last two weeks (counting from the match while none ever did). */
	static boolean isStale(MentorshipRequest match, List<Meeting> sessions, Instant now) {
		return staleSince(match, sessions, now) != null;
	}

	/** When a stale match last met, or was accepted if it never did; null while it is not stale. */
	static @Nullable Instant staleSince(MentorshipRequest match, List<Meeting> sessions, Instant now) {
		Instant last = matchedAt(match);
		for (Meeting meeting : sessions) {
			PeerSessionState state = ProgramPeerSessionService.stateOf(meeting, now);
			if (state == PeerSessionState.PLANNED) {
				return null;
			}
			if (TOOK_PLACE.contains(state) && meeting.getScheduledAt().isAfter(last)) {
				last = meeting.getScheduledAt();
			}
		}
		return last.isBefore(now.minus(STALE_DAYS, ChronoUnit.DAYS)) ? last : null;
	}

	/** Sessions that took place and ended over 48 hours ago with no meeting report sent for them. */
	private int lateMeetingReports(Map<UUID, List<Meeting>> sessions, Instant now) {
		List<Meeting> due = sessions.values().stream()
				.flatMap(List::stream)
				.filter(meeting -> TOOK_PLACE.contains(ProgramPeerSessionService.stateOf(meeting, now))
						&& endOf(meeting).plus(REPORT_DUE_AFTER).isBefore(now))
				.toList();
		if (due.isEmpty()) {
			return 0;
		}
		Set<UUID> reported = meetingReportRepository.findByMeetingIdIn(ids(due, Meeting::getId)).stream()
				.filter(report -> report.getStatus() != PeerReportStatus.DRAFT)
				.map(PeerMeetingReport::getMeetingId)
				.collect(Collectors.toSet());
		return (int) due.stream().filter(meeting -> !reported.contains(meeting.getId())).count();
	}

	/**
	 * Sent meeting reports whose mentor asked for the coordinator's support, while their week is still in review: the
	 * week's approval (or its seven days running out) closes them, as it approves the report.
	 */
	private int flaggedReports(Set<UUID> peerIds) {
		if (peerIds.isEmpty()) {
			return 0;
		}
		List<PeerMeetingReport> flagged = meetingReportRepository
				.findByProgramIdInAndStatusInOrderBySubmittedAtAsc(peerIds, List.of(PeerReportStatus.IN_REVIEW))
				.stream()
				.filter(report -> Boolean.TRUE.equals(report.getCoordinatorSupportNeeded()))
				.toList();
		if (flagged.isEmpty()) {
			return 0;
		}
		Map<UUID, Meeting> meetings = meetingRepository.findAllById(ids(flagged, PeerMeetingReport::getMeetingId))
				.stream()
				.collect(Collectors.toMap(Meeting::getId, Function.identity()));
		PeerReportStatuses.Lookup shown = statuses.lookup();
		return (int) flagged.stream()
				.filter(report -> {
					Meeting meeting = meetings.get(report.getMeetingId());
					return meeting != null && meeting.getScheduledAt() != null
							&& shown.of(report.getStatus(), report.getMentorId(),
									calendar.dateOf(meeting.getScheduledAt()),
									report.getProgramId()) == PeerReportStatus.IN_REVIEW;
				})
				.count();
	}

	/** "Haftalık raporlar": due each Monday 23:59 for the week before, shown at that minute. */
	private List<CoordinatorOverviewResponse.AgendaItem> reportDeadlines(List<Program> peer, Instant from,
			Instant to) {
		List<CoordinatorOverviewResponse.AgendaItem> items = new ArrayList<>();
		for (LocalDate day = calendar.dateOf(from); calendar.startOf(day).isBefore(to); day = day.plusDays(1)) {
			if (!calendar.weekStartOf(day).equals(day)) {
				continue;
			}
			Instant due = dueOn(day);
			if (due.isBefore(from) || !due.isBefore(to)) {
				continue;
			}
			for (Program program : peer) {
				items.add(new CoordinatorOverviewResponse.AgendaItem(CoordinatorAgendaKind.DEADLINE,
						Texts.forRequest("label.peerWeeklyReportsDue"), program.getName(), due, false));
			}
		}
		return items;
	}

	private static CoordinatorOverviewResponse.@Nullable NextMeeting nextSession(List<Meeting> ahead,
			Map<UUID, List<Meeting>> sessions, Instant now) {
		Meeting next = ahead.stream()
				.filter(meeting -> !meeting.getScheduledAt().isBefore(now))
				.findFirst()
				.orElse(null);
		if (next == null) {
			return null;
		}
		MentorshipRequest match = next.getMentorshipRequest();
		// The match's mentor, loaded with it: a peer session is always with the mentor who took the request.
		AppUser mentor = match.getMentor();
		int sequence = (int) sessions.getOrDefault(match.getId(), List.of()).stream()
				.filter(meeting -> meeting.getStatus() != MeetingStatus.CANCELLED
						&& !meeting.getScheduledAt().isAfter(next.getScheduledAt()))
				.count();
		return new CoordinatorOverviewResponse.NextMeeting(
				next.getId(),
				Texts.forRequest("label.peerSession"),
				next.getScheduledAt(),
				next.getDurationMinutes(),
				next.getMeetLink(),
				sequence,
				mentor.getId(),
				mentor.getFullName(),
				mentor.getJobTitle(),
				next.getOrganization().getId(),
				match.getRequester().getFullName(),
				null,
				true);
	}

	/**
	 * The weekly summaries waiting for review, oldest sent first, by the review queue's rule: in review and not yet
	 * past its seven days, and never the caller's own.
	 */
	private List<CoordinatorOverviewResponse.ReportToReview> reportsToReview(AppUser actor, List<Program> peer,
			Instant now) {
		if (peer.isEmpty()) {
			return List.of();
		}
		Map<UUID, String> programNames = peer.stream().collect(Collectors.toMap(Program::getId, Program::getName));
		List<PeerWeeklyReport> weeks = weeklyReportRepository
				.findByProgramIdInAndStatusInOrderBySubmittedAtAsc(programNames.keySet(),
						List.of(PeerReportStatus.IN_REVIEW))
				.stream()
				.filter(week -> statuses.ofWeek(week) == PeerReportStatus.IN_REVIEW)
				.filter(week -> !week.getMentorId().equals(actor.getId()))
				.toList();
		if (weeks.isEmpty()) {
			return List.of();
		}
		Map<UUID, String> mentors = userRepository.findAllById(ids(weeks, PeerWeeklyReport::getMentorId)).stream()
				.collect(Collectors.toMap(AppUser::getId, user -> Objects.requireNonNullElse(user.getFullName(), "")));
		return weeks.stream()
				.map(week -> new CoordinatorOverviewResponse.ReportToReview(
						week.getId(),
						week.getProgramId(),
						programNames.getOrDefault(week.getProgramId(), ""),
						mentors.getOrDefault(week.getMentorId(), ""),
						week.getWeekStart(),
						daysSince(week.getSubmittedAt(), now)))
				.toList();
	}

	private static CoordinatorOverviewResponse.PeerWait wait(MentorshipRequest request, Instant since, Instant now) {
		Program program = request.getProgram();
		return new CoordinatorOverviewResponse.PeerWait(
				request.getId(),
				program.getId(),
				program.getName(),
				request.getMentor().getFullName(),
				request.getRequester().getFullName(),
				daysSince(since, now));
	}

	private static String pair(MentorshipRequest request) {
		return request.getMentor().getFullName() + " ↔ " + request.getRequester().getFullName();
	}

	/** When the match was made; a request accepted before that was recorded counts from its creation. */
	static Instant matchedAt(MentorshipRequest match) {
		return match.getAcceptedAt() != null ? match.getAcceptedAt() : match.getCreatedAt();
	}

	private static Instant endOf(Meeting meeting) {
		return meeting.getScheduledAt()
				.plus(Duration.ofMinutes(Objects.requireNonNullElse(meeting.getDurationMinutes(), 0)));
	}

	private static int daysSince(@Nullable Instant since, Instant now) {
		return since == null ? 0 : (int) Math.max(0, ChronoUnit.DAYS.between(since, now));
	}

	private static <T> Set<UUID> ids(List<T> rows, Function<T, UUID> id) {
		Set<UUID> ids = new HashSet<>();
		rows.forEach(row -> ids.add(id.apply(row)));
		return ids;
	}
}
