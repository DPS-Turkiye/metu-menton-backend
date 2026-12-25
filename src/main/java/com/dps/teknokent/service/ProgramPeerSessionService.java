package com.dps.teknokent.service;

import java.text.Collator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerSessionState;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.dto.responses.PageResponse;
import com.dps.teknokent.dto.responses.ProgramPeerSessionDetailResponse;
import com.dps.teknokent.dto.responses.ProgramPeerSessionsResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.util.Texts;

/**
 * Görüşmeler (#144 B): one row per peer session of a program, for its coordinators and admins, with the filters and
 * the export of the program report. The access rule and which meetings belong to the program are the report's own.
 */
@Service
public class ProgramPeerSessionService {

	static final int MAX_PAGE_SIZE = 100;
	// Keeps page × size far from an int overflow.
	static final int MAX_PAGE = 10_000;
	private static final int SCALE = 5;
	private static final Collator TURKISH_ORDER = Collator.getInstance(Locale.forLanguageTag("tr"));

	private final ProgramReportService programReportService;
	private final MeetingFeedbackRepository meetingFeedbackRepository;
	private final SessionMinutes sessionMinutes;
	private final PeerReportReviewService reportReview;
	private final Clock clock;

	@Autowired
	public ProgramPeerSessionService(ProgramReportService programReportService,
			MeetingFeedbackRepository meetingFeedbackRepository, SessionMinutes sessionMinutes,
			PeerReportReviewService reportReview) {
		this(programReportService, meetingFeedbackRepository, sessionMinutes, reportReview, Clock.systemUTC());
	}

	ProgramPeerSessionService(ProgramReportService programReportService,
			MeetingFeedbackRepository meetingFeedbackRepository, SessionMinutes sessionMinutes,
			PeerReportReviewService reportReview, Clock clock) {
		this.programReportService = programReportService;
		this.meetingFeedbackRepository = meetingFeedbackRepository;
		this.sessionMinutes = sessionMinutes;
		this.reportReview = reportReview;
		this.clock = clock;
	}

	/** Filters left out match every session; days are the report's (the current month without them). */
	public record Filter(
			@Nullable LocalDate from,
			@Nullable LocalDate to,
			@Nullable UUID mentorId,
			@Nullable UUID menteeId,
			@Nullable PeerSessionState state) {
	}

	@Transactional(readOnly = true)
	public ProgramPeerSessionsResponse sessions(UUID actorId, UUID programId, Filter filter, int page, int size) {
		int safePage = Math.clamp(page, 0, MAX_PAGE);
		int safeSize = Math.clamp(size, 1, MAX_PAGE_SIZE);
		return list(actorId, programId, filter, rows -> {
			int start = (int) Math.min((long) safePage * safeSize, rows.size());
			int end = Math.min(start + safeSize, rows.size());
			return PageResponse.of(rows.subList(start, end), safePage, safeSize, rows.size());
		});
	}

	/** Every row the filter matches, unpaged, for the export. */
	@Transactional(readOnly = true)
	public ProgramPeerSessionsResponse allSessions(UUID actorId, UUID programId, Filter filter) {
		return list(actorId, programId, filter,
				rows -> PageResponse.of(rows, 0, Math.max(rows.size(), 1), rows.size()));
	}

	/**
	 * One session of the program, as Görüşmeler lists it, with where its meeting report stands for the caller. A
	 * meeting that is not one of the program's peer sessions is not found, by the same rule the list uses.
	 */
	@Transactional(readOnly = true)
	public ProgramPeerSessionDetailResponse session(UUID actorId, UUID programId, UUID meetingId) {
		Program program = programReportService.peerProgram(actorId, programId);
		Meeting meeting = programReportService.peerSession(program, meetingId)
				.orElseThrow(() -> new ResourceNotFoundException("Peer session not found: " + meetingId));
		List<Meeting> one = List.of(meeting);
		ProgramPeerSessionsResponse.Row row = row(meeting, sessionMinutes.of(one).applyAsInt(meeting),
				stateOf(meeting, clock.instant()), menteeRatings(one).get(meeting.getId()));
		PeerReportReviewService.SessionReport report = reportReview.sessionReport(actorId, programId, meeting,
				menteeOf(meeting).getId());
		return new ProgramPeerSessionDetailResponse(row, report.state(), report.reportId());
	}

	/** The list and its choices for the filter's days; only how its rows are paged differs between screen and file. */
	private ProgramPeerSessionsResponse list(UUID actorId, UUID programId, Filter filter,
			Function<List<ProgramPeerSessionsResponse.Row>, PageResponse<ProgramPeerSessionsResponse.Row>> paging) {
		Program program = programReportService.peerProgram(actorId, programId);
		LocalDate first = ProgramReportService.firstDay(filter.from());
		LocalDate last = lastDay(first, filter.to());
		List<Meeting> inRange = programReportService.peerSessionsIn(program, first, last);
		return new ProgramPeerSessionsResponse(program.getId(), first, last, paging.apply(rows(inRange, filter)),
				mentorsOf(inRange), menteesOf(inRange));
	}

	/**
	 * The report's last day, at most a year after the first: every page and the export load the whole range, so an
	 * open-ended one would grow with the program's history.
	 */
	private static LocalDate lastDay(LocalDate first, @Nullable LocalDate to) {
		LocalDate last = ProgramReportService.lastDay(first, to);
		if (last.isAfter(first.plusYears(1))) {
			throw new InvalidRequestException(Texts.forRequest("error.peerSessionsRangeTooLong"));
		}
		return last;
	}

	private List<ProgramPeerSessionsResponse.Row> rows(List<Meeting> inRange, Filter filter) {
		List<Meeting> meetings = inRange.stream()
				// Newest first, and the id settles a tie, so two sessions at one time keep their order across pages.
				.sorted(Comparator.comparing(Meeting::getScheduledAt).reversed().thenComparing(Meeting::getId))
				.filter(meeting -> filter.mentorId() == null || (meeting.getMentor() != null
						&& meeting.getMentor().getId().equals(filter.mentorId())))
				.filter(meeting -> filter.menteeId() == null
						|| menteeOf(meeting).getId().equals(filter.menteeId()))
				.toList();
		Map<UUID, Double> ratings = menteeRatings(meetings);
		ToIntFunction<Meeting> minutesOf = sessionMinutes.of(meetings);
		Instant now = clock.instant();
		return meetings.stream()
				.map(meeting -> row(meeting, minutesOf.applyAsInt(meeting), stateOf(meeting, now),
						ratings.get(meeting.getId())))
				.filter(row -> filter.state() == null || row.state() == filter.state())
				.toList();
	}

	private static List<ProgramPeerSessionsResponse.Person> mentorsOf(List<Meeting> meetings) {
		return people(meetings.stream().map(Meeting::getMentor).filter(Objects::nonNull).toList());
	}

	private static List<ProgramPeerSessionsResponse.Person> menteesOf(List<Meeting> meetings) {
		return people(meetings.stream().map(ProgramPeerSessionService::menteeOf).toList());
	}

	private static List<ProgramPeerSessionsResponse.Person> people(List<AppUser> users) {
		Map<UUID, ProgramPeerSessionsResponse.Person> byId = new LinkedHashMap<>();
		users.forEach(user -> byId.putIfAbsent(user.getId(),
				new ProgramPeerSessionsResponse.Person(user.getId(), user.getFullName())));
		return byId.values().stream()
				.sorted(Comparator.comparing(ProgramPeerSessionsResponse.Person::name, TURKISH_ORDER))
				.toList();
	}

	static PeerSessionState stateOf(Meeting meeting, Instant now) {
		if (meeting.getStatus() == MeetingStatus.CANCELLED) {
			return PeerSessionState.CANCELLED;
		}
		if (meeting.getHeldConfirmedAt() != null) {
			return PeerSessionState.HELD;
		}
		if (meeting.getNoShowAt() != null) {
			return PeerSessionState.NO_SHOW;
		}
		// Still going on is still planned: it waits for a mark only once it has ended.
		Instant end = meeting.getScheduledAt().plus(Duration.ofMinutes(Objects.requireNonNullElse(
				meeting.getDurationMinutes(), 0)));
		return end.isAfter(now) ? PeerSessionState.PLANNED : PeerSessionState.UNMARKED;
	}

	/**
	 * Each session's score from the student who asked for the mentoring. The mentor's own feedback, if any, is not the
	 * session's rating.
	 */
	private Map<UUID, Double> menteeRatings(List<Meeting> meetings) {
		if (meetings.isEmpty()) {
			return Map.of();
		}
		Map<UUID, UUID> menteeByMeeting = meetings.stream()
				.collect(Collectors.toMap(Meeting::getId, meeting -> menteeOf(meeting).getId()));
		Map<UUID, Double> ratings = new HashMap<>();
		for (MeetingFeedback feedback : meetingFeedbackRepository.findByMeetingIdIn(menteeByMeeting.keySet())) {
			UUID meetingId = feedback.getMeeting().getId();
			if (!feedback.getAuthor().getId().equals(menteeByMeeting.get(meetingId))) {
				continue;
			}
			Double score = average(feedback.getRatings());
			if (score != null) {
				ratings.put(meetingId, score);
			}
		}
		return ratings;
	}

	private static @Nullable Double average(List<Integer> ratings) {
		List<Integer> valid = ratings.stream().filter(rating -> rating >= 1 && rating <= SCALE).toList();
		if (valid.isEmpty()) {
			return null;
		}
		double mean = valid.stream().mapToInt(Integer::intValue).average().orElse(0);
		return Math.round(mean * 10) / 10.0;
	}

	private static ProgramPeerSessionsResponse.Row row(Meeting meeting, int minutes, PeerSessionState state,
			@Nullable Double rating) {
		MentorshipRequest request = meeting.getMentorshipRequest();
		AppUser mentee = menteeOf(meeting);
		AppUser mentor = meeting.getMentor();
		return new ProgramPeerSessionsResponse.Row(
				meeting.getId(),
				meeting.getScheduledAt(),
				minutes,
				PeerMeetingFormat.of(request.getMeetingMode()),
				PeerTopicCategory.fromText(request.getSupportArea()),
				mentor == null ? null : new ProgramPeerSessionsResponse.Person(mentor.getId(), mentor.getFullName()),
				new ProgramPeerSessionsResponse.Person(mentee.getId(), mentee.getFullName()),
				state,
				rating);
	}

	/** Only peer sessions reach here, and each was booked on a request. */
	private static AppUser menteeOf(Meeting meeting) {
		return meeting.getMentorshipRequest().getRequester();
	}
}
