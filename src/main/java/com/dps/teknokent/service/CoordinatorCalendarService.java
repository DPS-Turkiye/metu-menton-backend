package com.dps.teknokent.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.CoordinatorAgendaKind;
import com.dps.teknokent.domain.CoordinatorMentorshipHealth;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.ProgramEventKind;
import com.dps.teknokent.dto.responses.CoordinatorCalendarResponse;
import com.dps.teknokent.dto.responses.CoordinatorMentorshipResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramEvent;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.ProgramEventRepository;
import com.dps.teknokent.service.CoordinatorPeerOverviewService.PlacedSession;
import com.dps.teknokent.service.CoordinatorProgramService.Snapshot;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * The coordinator's Takvim: every meeting of the teams in their programs plus the programs' own events and
 * deadlines, with a mentor's overlapping meetings flagged as conflicts.
 */
@Service
@RequiredArgsConstructor
public class CoordinatorCalendarService {

	static final int MAX_RANGE_DAYS = 62;
	private static final int DEFAULT_MEETING_MINUTES = 60;

	private final CoordinatorProgramService programService;
	private final CoordinatorMentorshipService mentorshipService;
	private final ProgramEventRepository programEventRepository;
	private final TranscriptBotCapacityService transcriptBotCapacity;
	private final CoordinatorPeerOverviewService peerOverview;

	@Transactional(readOnly = true)
	public CoordinatorCalendarResponse calendar(UUID actorId, UUID programId, LocalDate from, LocalDate to) {
		if (to.isBefore(from)) {
			throw new InvalidRequestException("The range cannot end before it starts.");
		}
		if (ChronoUnit.DAYS.between(from, to) >= MAX_RANGE_DAYS) {
			throw new InvalidRequestException("The calendar range is limited to " + MAX_RANGE_DAYS + " days.");
		}
		AppUser actor = programService.requireCoordinatorOrAdmin(actorId);
		List<Program> managed = programService.managedPrograms(actor);
		List<Program> scope = programService.scopeOf(actorId, managed, programId);
		Snapshot snapshot = programService.snapshot(scope);
		Instant rangeStart = from.atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
		Instant rangeEnd = to.plusDays(1).atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();

		List<CoordinatorMentorshipResponse> mentorships = mentorshipService.list(actorId, programId);
		Map<String, CoordinatorMentorshipResponse> mentorshipOfPair = mentorships.stream()
				.collect(Collectors.toMap(
						row -> CoordinatorProgramService.pairKey(row.mentorId(), row.organizationId()),
						Function.identity(),
						(first, second) -> first));

		// A meeting is shown under the program it was held in, also after its team moved to another one.
		record Placed(Meeting meeting, Program program) {
		}
		List<Placed> placed = new ArrayList<>();
		Set<UUID> seen = new HashSet<>();
		for (Program program : scope) {
			for (UUID organizationId : CoordinatorProgramService.activityTeams(snapshot, program)) {
				for (Meeting meeting : snapshot.meetingsByOrganization().getOrDefault(organizationId, List.of())) {
					Instant at = meeting.getScheduledAt();
					if (meeting.getStatus() != MeetingStatus.CANCELLED && at != null
							&& !at.isBefore(rangeStart) && at.isBefore(rangeEnd)
							&& !seen.contains(meeting.getId())
							&& CoordinatorProgramService.countsIn(meeting, program, snapshot)) {
						seen.add(meeting.getId());
						placed.add(new Placed(meeting, program));
					}
				}
			}
		}
		List<PlacedSession> peerSessions = peerOverview.sessions(actor, scope, rangeStart, rangeEnd).stream()
				.filter(session -> !seen.contains(session.meeting().getId()))
				.toList();
		List<Booked> booked = new ArrayList<>();
		for (Placed entry : placed) {
			AppUser mentor = entry.meeting().getMentor();
			if (mentor != null) {
				booked.add(new Booked(entry.meeting(), mentor));
			}
		}
		peerSessions.forEach(session -> booked.add(new Booked(session.meeting(), session.match().getMentor())));
		List<CoordinatorCalendarResponse.Conflict> conflicts = conflicts(booked);
		Set<UUID> conflicting = conflicts.stream()
				.flatMap(conflict -> conflict.meetingIds().stream())
				.collect(Collectors.toSet());

		List<Meeting> recorded = transcriptBotCapacity.recordedAround(rangeStart, rangeEnd);
		List<CoordinatorCalendarResponse.Item> items = new ArrayList<>();
		for (Placed entry : placed) {
			Meeting meeting = entry.meeting();
			Program program = entry.program();
			UUID mentorId = meeting.getMentor() == null ? null : meeting.getMentor().getId();
			CoordinatorMentorshipResponse mentorship = mentorId == null
					? null
					: mentorshipOfPair
							.get(CoordinatorProgramService.pairKey(mentorId, meeting.getOrganization().getId()));
			items.add(new CoordinatorCalendarResponse.Item(
					meeting.getId(),
					CoordinatorAgendaKind.MEETING,
					CoordinatorProgramService.meetingTitle(meeting),
					meeting.getScheduledAt(),
					endOf(meeting),
					program.getId(),
					program.getName(),
					mentorship == null ? null : mentorship.id(),
					mentorId,
					meeting.getMentor() == null ? null : meeting.getMentor().getFullName(),
					meeting.getOrganization().getId(),
					meeting.getOrganization().getName(),
					mentorship == null ? null : mentorship.topic(),
					sequence(meeting, snapshot),
					meeting.getMeetLink(),
					null,
					conflicting.contains(meeting.getId()),
					TranscriptBotCapacityService.peak(recorded, meeting.getScheduledAt(), endOf(meeting), null),
					false));
		}
		for (PlacedSession session : peerSessions) {
			Meeting meeting = session.meeting();
			AppUser mentor = session.match().getMentor();
			PeerTopicCategory category = PeerTopicCategory.fromText(session.match().getSupportArea());
			items.add(new CoordinatorCalendarResponse.Item(
					meeting.getId(),
					CoordinatorAgendaKind.MEETING,
					Texts.forRequest("label.peerSession"),
					meeting.getScheduledAt(),
					endOf(meeting),
					session.program().getId(),
					session.program().getName(),
					null,
					mentor.getId(),
					mentor.getFullName(),
					meeting.getOrganization().getId(),
					session.match().getRequester().getFullName(),
					category == null ? null : Texts.forRequest("peerTopic." + category.name()),
					session.sequence(),
					meeting.getMeetLink(),
					null,
					conflicting.contains(meeting.getId()),
					TranscriptBotCapacityService.peak(recorded, meeting.getScheduledAt(), endOf(meeting), null),
					true));
		}
		Map<UUID, String> programNames = scope.stream().collect(Collectors.toMap(Program::getId, Program::getName));
		List<ProgramEvent> events = scope.isEmpty()
				? List.of()
				: programEventRepository.findByProgramIdInAndStartsAtBetweenOrderByStartsAtAsc(
						programNames.keySet(), rangeStart, rangeEnd.minusMillis(1));
		for (ProgramEvent event : events) {
			items.add(new CoordinatorCalendarResponse.Item(
					event.getId(),
					event.getKind() == ProgramEventKind.DEADLINE ? CoordinatorAgendaKind.DEADLINE
							: CoordinatorAgendaKind.EVENT,
					event.getTitle(),
					event.getStartsAt(),
					event.getEndsAt(),
					event.getProgramId(),
					programNames.get(event.getProgramId()),
					null,
					null,
					null,
					null,
					null,
					null,
					null,
					null,
					event.getDescription(),
					false,
					null,
					false));
		}
		items.sort(Comparator.comparing(CoordinatorCalendarResponse.Item::startsAt));

		int deadlines = (int) events.stream().filter(event -> event.getKind() == ProgramEventKind.DEADLINE).count();
		int unscheduledRisky = (int) mentorships.stream()
				.filter(row -> row.health() == CoordinatorMentorshipHealth.RISKY && row.nextMeetingAt() == null)
				.count();
		return new CoordinatorCalendarResponse(
				from,
				to,
				items,
				conflicts,
				new CoordinatorCalendarResponse.Summary(placed.size() + peerSessions.size(), events.size() - deadlines,
						deadlines,
						unscheduledRisky),
				transcriptBotCapacity.capacity());
	}

	/** A meeting with the mentor holding it: a team meeting's own mentor, or a peer session's match mentor. */
	record Booked(Meeting meeting, AppUser mentor) {
	}

	/** Groups each mentor's meetings into runs that overlap in time; every run of two or more is a conflict. */
	static List<CoordinatorCalendarResponse.Conflict> conflicts(List<Booked> booked) {
		Map<UUID, List<Booked>> byMentor = new HashMap<>();
		for (Booked entry : booked) {
			byMentor.computeIfAbsent(entry.mentor().getId(), key -> new ArrayList<>()).add(entry);
		}
		List<List<Booked>> runs = new ArrayList<>();
		for (List<Booked> mentorMeetings : byMentor.values()) {
			mentorMeetings.sort(Comparator.comparing(entry -> entry.meeting().getScheduledAt()));
			List<Booked> run = new ArrayList<>();
			Instant runEnd = null;
			for (Booked entry : mentorMeetings) {
				if (runEnd != null && entry.meeting().getScheduledAt().isBefore(runEnd)) {
					run.add(entry);
					runEnd = later(runEnd, endOf(entry.meeting()));
					continue;
				}
				runs.add(run);
				run = new ArrayList<>(List.of(entry));
				runEnd = endOf(entry.meeting());
			}
			runs.add(run);
		}
		return runs.stream()
				.filter(run -> run.size() > 1)
				.sorted(Comparator.comparing(run -> run.getFirst().meeting().getScheduledAt()))
				.map(run -> new CoordinatorCalendarResponse.Conflict(
						run.getFirst().mentor().getId(),
						run.getFirst().mentor().getFullName(),
						run.stream().map(entry -> entry.meeting().getId()).toList()))
				.toList();
	}

	/** The meeting's number within its mentor–team pair, counting every earlier meeting that was not cancelled. */
	private static @Nullable Integer sequence(Meeting meeting, Snapshot snapshot) {
		if (meeting.getMentor() == null) {
			return null;
		}
		UUID mentorId = meeting.getMentor().getId();
		return (int) snapshot.meetingsByOrganization().getOrDefault(meeting.getOrganization().getId(), List.of())
				.stream()
				.filter(other -> other.getStatus() != MeetingStatus.CANCELLED
						&& other.getScheduledAt() != null
						&& !other.getScheduledAt().isAfter(meeting.getScheduledAt())
						&& other.getMentor() != null
						&& other.getMentor().getId().equals(mentorId))
				.count();
	}

	private static Instant endOf(Meeting meeting) {
		int minutes = meeting.getDurationMinutes() == null ? DEFAULT_MEETING_MINUTES : meeting.getDurationMinutes();
		return meeting.getScheduledAt().plus(minutes, ChronoUnit.MINUTES);
	}

	private static Instant later(Instant a, Instant b) {
		return a.isAfter(b) ? a : b;
	}
}
