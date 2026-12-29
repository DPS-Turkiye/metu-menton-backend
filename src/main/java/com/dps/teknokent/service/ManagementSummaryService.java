package com.dps.teknokent.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.BadgeKind;
import com.dps.teknokent.domain.BadgeStatus;
import com.dps.teknokent.domain.IskurSummaryAccess;
import com.dps.teknokent.domain.IskurWeekStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.PeerSessionState;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Attendance;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Iskur;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Peer;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.People;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Period;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Rating;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Sessions;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Topic;
import com.dps.teknokent.dto.responses.ProgramCountsResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurWorkWeek;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.UserBadge;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurWorkWeekRepository;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramAttendanceRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.UserBadgeRepository;

import lombok.RequiredArgsConstructor;

/**
 * Yönetim özeti: what a program did in a month or a semester, next to the one before. The sessions, ratings and
 * attendance are the program report's own, read for the period; everything leaves here as a total.
 */
@Service
@RequiredArgsConstructor
public class ManagementSummaryService {

	/** Under this many rated sessions the average is held back: one person's answer could be worked out from it. */
	static final int MIN_RATED_SESSIONS = 5;
	private static final Set<MentorshipRequestStatus> MATCHED = EnumSet.of(MentorshipRequestStatus.ACCEPTED,
			MentorshipRequestStatus.CANCELLED);

	private final ProgramReportService reports;
	private final ProgramAttendanceService attendance;
	private final IskurSummaryService iskurSummary;
	private final ProgramParticipantCounts participantCounts;
	private final ProgramFeatureAccess featureAccess;
	private final DomainLookupService domainLookupService;
	private final SessionMinutes sessionMinutes;
	private final PeerReportCalendar calendar;
	private final ProgramRepository programs;
	private final AppUserRepository users;
	private final MentorshipRequestRepository requests;
	private final MeetingFeedbackRepository feedback;
	private final ProgramAttendanceRepository checkIns;
	private final IskurWorkWeekRepository workWeeks;
	private final UserBadgeRepository awards;

	/** {@code from} and {@code to} are inclusive days in the app's time zone; the current month when left out. */
	@Transactional(readOnly = true)
	public ManagementSummaryResponse summary(UUID actorId, UUID programId, @Nullable LocalDate from,
			@Nullable LocalDate to) {
		Instant now = calendar.now();
		SummaryPeriod period = readablePeriod(actorId, programId, from, to, now);
		AppUser actor = domainLookupService.requireUser(actorId);
		SummaryPeriod before = periodBefore(actor, period, calendar.dateOf(now));
		return new ManagementSummaryResponse(
				numbers(actor, period, now),
				before == null || !before.insideProgram() ? null : numbers(actor, before, now));
	}

	/** The days asked for in the program, once the caller is known to be one who may read its reports. */
	SummaryPeriod readablePeriod(UUID actorId, UUID programId, @Nullable LocalDate from, @Nullable LocalDate to,
			Instant now) {
		Program program = reports.requireNamedReportReader(actorId, programId);
		LocalDate first = PeerReportCalendar.requirePlausible(ProgramReportService.firstDay(from));
		LocalDate last = ProgramPeerSessionService.lastDay(first, to);
		return SummaryPeriod.of(program, first, last, calendar.dateOf(now));
	}

	private @Nullable SummaryPeriod periodBefore(AppUser actor, SummaryPeriod period, LocalDate today) {
		if (!period.isWholeProgram()) {
			return period.monthBefore();
		}
		Program before = semesterBefore(period.program(), today);
		// A reader who did not run that semester compares with nothing: its totals are not theirs to read.
		if (before == null || !featureAccess.of(actor, before).contains(ProgramFeature.PEER_MENTORING)) {
			return null;
		}
		return period.semesterBefore(before);
	}

	/** Semesters are not linked to each other: the one before is the finished one that started last before this. */
	private @Nullable Program semesterBefore(Program program, LocalDate today) {
		LocalDate start = program.getStartDate();
		if (program.getProgramType() != ProgramType.SEMESTER || start == null) {
			return null;
		}
		return programs.findByProgramType(ProgramType.SEMESTER).stream()
				.filter(other -> finished(other, today))
				.filter(other -> other.getStartDate() != null && other.getStartDate().isBefore(start))
				.max(Comparator.comparing(Program::getStartDate))
				.orElse(null);
	}

	private static boolean finished(Program program, LocalDate today) {
		return program.getStatus() == ProgramStatus.COMPLETED || (program.getStatus() == ProgramStatus.ACTIVE
				&& program.getEndDate() != null && program.getEndDate().isBefore(today));
	}

	private Period numbers(AppUser actor, SummaryPeriod period, Instant now) {
		Program program = period.program();
		IskurSummaryAccess access = iskurSummary.accessOf(actor, program);
		Peer peer = null;
		Iskur iskur = null;
		if (period.insideProgram()) {
			peer = peer(period, now);
			if (access == IskurSummaryAccess.AVAILABLE) {
				iskur = iskurSummary.of(period, now);
			}
		}
		return new Period(program.getId(), program.getName(), period.from(), period.to(),
				period.begun() ? period.last() : null, period.running(), peer, access, iskur);
	}

	private Peer peer(SummaryPeriod period, Instant now) {
		Program program = period.program();
		List<Meeting> held = reports.heldSessionsIn(program, period.from(), period.last());
		Set<UUID> active = activeStudents(period, held, now);
		int mentorsWithSession = (int) held.stream()
				.filter(meeting -> meeting.getMentor() != null)
				.map(meeting -> meeting.getMentor().getId())
				.distinct()
				.count();
		People people = new People(enrolled(period, now), active.size(), peerMentors(period, now), mentorsWithSession,
				awards.countFirstAwards(program.getId(), BadgeService.GATE, period.start(), period.end(now)),
				badgesEarned(period, active, now));
		return new Peer(people, activeMatches(period, now), sessions(period, held, now), rating(program, held),
				attendance(period, now));
	}

	/**
	 * Who was enrolled when is not stored, so only a period with today in it has this number. A finished program has
	 * none even then: the launch of the next one moved its students there.
	 */
	private @Nullable Integer enrolled(SummaryPeriod period, Instant now) {
		LocalDate today = calendar.dateOf(now);
		if (!period.last().equals(today) || finished(period.program(), today)) {
			return null;
		}
		ProgramCountsResponse.Peer counts = participantCounts.of(List.of(period.program()))
				.getOrDefault(period.program().getId(), ProgramCountsResponse.NONE).peer();
		return counts == null ? null : counts.students();
	}

	/**
	 * The students who did something in the period. A launch moves a semester's students to the next one, so they are
	 * found by what they did here and not by the program they are in. The İŞKUR logs count for every reader alike:
	 * this is one total and tells nothing about a unit.
	 */
	private Set<UUID> activeStudents(SummaryPeriod period, List<Meeting> held, Instant now) {
		UUID programId = period.program().getId();
		Instant start = period.start();
		Instant end = period.end(now);
		Set<UUID> people = new HashSet<>(requests.findRequesterIdsWhoAskedIn(programId, start, end));
		people.addAll(checkIns.findUserIdsCheckedIn(programId, start, end));
		workWeeks.findByProgramIdAndWeekStartBetween(programId, period.from(), period.last()).stream()
				.filter(week -> week.getStatus() != IskurWeekStatus.DRAFT)
				.map(IskurWorkWeek::getUserId)
				.forEach(people::add);
		for (Meeting meeting : held) {
			if (meeting.getMentor() != null) {
				people.add(meeting.getMentor().getId());
			}
			if (meeting.getMentorshipRequest() != null) {
				people.add(meeting.getMentorshipRequest().getRequester().getId());
			}
		}
		// A session's mentor may be staff; a peer mentor is a student too.
		return users.findAllById(people).stream()
				.filter(person -> person.has(UserRole.MENTEE))
				.map(AppUser::getId)
				.collect(Collectors.toSet());
	}

	private int peerMentors(SummaryPeriod period, Instant now) {
		Instant end = period.end(now);
		return (int) awards.findByProgramIdAndBadgeCodeOrderByAwardedAtDesc(period.program().getId(),
				BadgeService.GATE).stream()
				.filter(award -> award.getAwardedAt().isBefore(end)
						&& lastsPast(award.getRevokedAt(), end)
						&& lastsPast(award.getExpiresAt(), end))
				.map(UserBadge::getUserId)
				.distinct()
				.count();
	}

	private static boolean lastsPast(@Nullable Instant ended, Instant moment) {
		return ended == null || !ended.isBefore(moment);
	}

	/** Achievement badges are stored without a program, so they go by the people active in this one. */
	private int badgesEarned(SummaryPeriod period, Set<UUID> active, Instant now) {
		return (int) awards.findByAwardedAtGreaterThanEqualAndAwardedAtLessThan(period.start(), period.end(now))
				.stream()
				.filter(award -> award.getBadgeCode().kind() == BadgeKind.ACHIEVEMENT
						&& award.getStatus() != BadgeStatus.REVOKED
						&& active.contains(award.getUserId()))
				.count();
	}

	private int activeMatches(SummaryPeriod period, Instant now) {
		Instant end = period.end(now);
		return (int) requests.findByProgramIdInAndStatusIn(List.of(period.program().getId()), MATCHED).stream()
				.filter(match -> PeerTopicCategory.fromText(match.getSupportArea()) != null)
				.filter(match -> match.getAcceptedAt() != null && match.getAcceptedAt().isBefore(end)
						&& lastsPast(match.getCancelledAt(), end))
				.count();
	}

	private Sessions sessions(SummaryPeriod period, List<Meeting> held, Instant now) {
		Map<PeerSessionState, Long> states = reports
				.peerSessionsIn(period.program(), period.from(), period.last()).stream()
				.collect(Collectors.groupingBy(meeting -> ProgramPeerSessionService.stateOf(meeting, now),
						Collectors.counting()));
		ToIntFunction<Meeting> minutesOf = sessionMinutes.of(held);
		var total = ProgramStatisticsService.summarizeSessions(held, true, minutesOf, now).counts();

		return new Sessions(total.held(), total.minutes(), count(states, PeerSessionState.CANCELLED),
				count(states, PeerSessionState.NO_SHOW), count(states, PeerSessionState.UNMARKED),
				topics(held, minutesOf, now));
	}

	/**
	 * The held sessions by topic: every category, then the ones without. A group session is several meetings, one per
	 * team; it goes to one topic whole, so the topics add up.
	 */
	static List<Topic> topics(List<Meeting> held, ToIntFunction<Meeting> minutesOf, Instant now) {
		Map<Object, List<Meeting>> bySession = held.stream()
				.collect(Collectors.groupingBy(ProgramReportService::sessionKey));
		Map<@Nullable PeerTopicCategory, List<Meeting>> byTopic = new HashMap<>();
		bySession.values()
				.forEach(session -> byTopic.computeIfAbsent(topicOf(session), key -> new ArrayList<>())
						.addAll(session));
		List<@Nullable PeerTopicCategory> categories = new ArrayList<>(List.of(PeerTopicCategory.values()));
		categories.add(null);
		return categories.stream()
				.map(category -> {
					var counts = ProgramStatisticsService.summarizeSessions(
							byTopic.getOrDefault(category, List.of()), true, minutesOf, now).counts();
					return new Topic(category, counts.held(), counts.minutes());
				})
				.toList();
	}

	private static int count(Map<PeerSessionState, Long> states, PeerSessionState state) {
		return states.getOrDefault(state, 0L).intValue();
	}

	private static @Nullable PeerTopicCategory topicOf(List<Meeting> session) {
		return session.stream()
				.map(Meeting::getMentorshipRequest)
				.filter(request -> request != null)
				.map(MentorshipRequest::getSupportArea)
				.map(PeerTopicCategory::fromText)
				.filter(category -> category != null)
				.min(Comparator.naturalOrder())
				.orElse(null);
	}

	/** "x of y sessions rated" counts sessions as {@link #sessions} does: a group session once, whoever rated it. */
	private Rating rating(Program program, List<Meeting> held) {
		if (held.isEmpty()) {
			return new Rating(null, 0, 0);
		}
		Map<UUID, Object> sessionOf = held.stream()
				.collect(Collectors.toMap(Meeting::getId, ProgramReportService::sessionKey));
		List<MeetingFeedback> given = feedback.findMenteeFeedbackByMeetingIdIn(sessionOf.keySet()).stream()
				.filter(item -> !item.getRatings().isEmpty())
				.toList();
		int rated = (int) given.stream().map(item -> sessionOf.get(item.getMeeting().getId())).distinct().count();
		Double average = rated < MIN_RATED_SESSIONS
				? null
				: ProgramReportService.summarize(program.getId(), held.size(), given).average();
		return new Rating(average, rated, (int) sessionOf.values().stream().distinct().count());
	}

	/** Who should have checked in is known only for the people here now, so a finished semester has no rate. */
	private Attendance attendance(SummaryPeriod period, Instant now) {
		LocalDate today = calendar.dateOf(now);
		ProgramAttendanceService.CheckIns weeks = attendance.checkInsOf(period, today);
		if (weeks.expected() == 0 || finished(period.program(), today)) {
			return new Attendance(weeks.count(), null, null);
		}
		return new Attendance(weeks.count(), weeks.expected(), weeks.rate());
	}
}
