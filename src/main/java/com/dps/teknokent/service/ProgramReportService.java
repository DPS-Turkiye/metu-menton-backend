package com.dps.teknokent.service;

import java.text.Collator;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.dto.responses.AdminOverviewResponse;
import com.dps.teknokent.dto.responses.PageResponse;
import com.dps.teknokent.dto.responses.ProgramCancelledSessionsResponse;
import com.dps.teknokent.dto.responses.ProgramMeetingFeedbackResponse;
import com.dps.teknokent.dto.responses.ProgramMeetingRatingsResponse;
import com.dps.teknokent.dto.responses.ProgramSessionsResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.ProgramActivity;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/** Program raporu: the Raporlama numbers for one program. An admin reads any program, a coordinator their own. */
@Service
@RequiredArgsConstructor
public class ProgramReportService {

	private static final int SCALE = 5;
	static final int MAX_FEEDBACK_PAGE_SIZE = 50;
	// Keeps page × size far from an int overflow in the offset.
	static final int MAX_FEEDBACK_PAGE = 10_000;
	private static final Collator TURKISH = Collator.getInstance(Locale.forLanguageTag("tr"));

	private final CoordinatorProgramService programService;
	private final AppUserRepository appUserRepository;
	private final AdminOverviewService adminOverviewService;
	private final ProgramStartupRepository programStartupRepository;
	private final MeetingRepository meetingRepository;
	private final MeetingFeedbackRepository meetingFeedbackRepository;
	private final MentorshipRepository mentorshipRepository;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final SessionMinutes sessionMinutes;

	@Transactional(readOnly = true)
	public AdminOverviewResponse report(UUID actorId, UUID programId) {
		return adminOverviewService.programReport(peerProgram(actorId, programId));
	}

	/**
	 * The mentees' post-meeting ratings for the program's meetings held since {@code from} (all of them when null).
	 * Held is what the session list counts: the mentor marked it, so an unmarked meeting is not among them.
	 * Numbers only: the free-text note a mentee may leave is never read here.
	 */
	@Transactional(readOnly = true)
	public ProgramMeetingRatingsResponse meetingRatings(UUID actorId, UUID programId, LocalDate from) {
		Program program = peerProgram(actorId, programId);
		List<UUID> held = heldMeetingIds(program, from);
		List<MeetingFeedback> feedback = held.isEmpty()
				? List.of()
				: meetingFeedbackRepository.findMenteeFeedbackByMeetingIdIn(held);
		return summarize(program.getId(), held.size(), feedback);
	}

	/**
	 * Who rated whom: every feedback, mentor's and mentees', on the meetings {@link #meetingRatings} counts, newest
	 * meeting first. It carries names and free-text notes, so it is for the program's coordinators and admins only,
	 * and anyone else is refused outright (see {@link #requireNamedReportReader}).
	 */
	@Transactional(readOnly = true)
	public PageResponse<ProgramMeetingFeedbackResponse> meetingFeedback(
			UUID actorId, UUID programId, LocalDate from, int page, int size) {
		Program program = requireNamedReportReader(actorId, programId);
		int safePage = Math.clamp(page, 0, MAX_FEEDBACK_PAGE);
		int safeSize = Math.clamp(size, 1, MAX_FEEDBACK_PAGE_SIZE);
		List<UUID> held = heldMeetingIds(program, from);
		if (held.isEmpty()) {
			return PageResponse.of(List.of(), safePage, safeSize, 0);
		}
		Page<MeetingFeedback> rows = meetingFeedbackRepository.findByMeetingIdIn(held, PageRequest.of(
				safePage, safeSize,
				Sort.by(Sort.Order.desc("meeting.scheduledAt"), Sort.Order.desc("createdAt"), Sort.Order.asc("id"))));
		return PageResponse.from(rows.map(ProgramMeetingFeedbackResponse::from));
	}

	/**
	 * The gate of the reports that carry people's names: {@link #peerProgram}, but anyone it turns away gets a 403
	 * rather than the report's "can't change this program" 400.
	 */
	Program requireNamedReportReader(UUID actorId, UUID programId) {
		try {
			return peerProgram(actorId, programId);
		} catch (InvalidRequestException refused) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.programReportForbidden"));
		}
	}

	/** The program's meetings marked as held, on or after {@code from}. */
	private List<UUID> heldMeetingIds(Program program, LocalDate from) {
		Instant since = from == null ? Instant.EPOCH : from.atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
		return heldSessions(program, since, Instant.now()).stream().map(Meeting::getId).toList();
	}

	/**
	 * The program's meetings the mentor confirmed as held that started in [first, last] (days in the app's time zone),
	 * one row per team of a group session: what every report counts as held.
	 */
	List<Meeting> heldSessionsIn(Program program, LocalDate first, LocalDate last) {
		return heldSessions(program, first.atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant(),
				last.plusDays(1).atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant());
	}

	/**
	 * The peer mentoring among {@link #heldSessionsIn}: a team's meetings with its mentor are left out. A session
	 * booked with a student from the calendar has no peer topic, but it is held with their personal team.
	 */
	List<Meeting> heldPeerSessionsIn(Program program, LocalDate first, LocalDate last) {
		return heldSessionsIn(program, first, last).stream()
				.filter(meeting -> isPeerSession(meeting) || meeting.getOrganization().isPersonal())
				.toList();
	}

	private List<Meeting> heldSessions(Program program, Instant from, Instant until) {
		Set<UUID> teams = teamsOf(program);
		Set<UUID> everTeams = withFormerTeams(program, teams);
		if (everTeams.isEmpty()) {
			return List.of();
		}
		return heldHere(program, teams, everTeams, meetingRepository
				.findByOrganizationIdInAndHeldConfirmedAtIsNotNullAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(
						everTeams, from, until)
				.stream()
				.filter(meeting -> meeting.getStatus() != MeetingStatus.CANCELLED)
				.toList());
	}

	/** What makes meetings one session across a program: the same mentor at the same start. */
	static Object sessionKey(Meeting meeting) {
		return ProgramStatisticsService.slotKey(meeting, true);
	}

	/**
	 * The program's teams plus the ones that made a mentorship or a request in it and have since left: an admin moved
	 * them to another program, a coordinator removed them, or the next semester was launched. Their meetings from this
	 * program still count here. The requests bring in the students' personal teams, which the mentorships leave out.
	 */
	Set<UUID> withFormerTeams(Program program, Set<UUID> teams) {
		Set<UUID> all = new HashSet<>(teams);
		mentorshipRepository.findTeamsWithMentorshipIn(List.of(program.getId()))
				.forEach(team -> all.add(team.getOrganizationId()));
		all.addAll(mentorshipRequestRepository.findTeamIdsWithRequestIn(program.getId()));
		return all;
	}

	/**
	 * Of these teams' meetings, the ones held in this program. A team can be in several programs and can change
	 * programs, so a meeting of another program's mentorship is left out (see {@link ProgramActivity#countsIn}).
	 */
	List<Meeting> heldHere(Program program, Set<UUID> teams, Set<UUID> everTeams, List<Meeting> meetings) {
		if (meetings.isEmpty()) {
			return List.of();
		}
		Map<UUID, List<Mentorship>> mentorships = mentorshipRepository.findByOrganizationIdIn(everTeams).stream()
				.collect(Collectors.groupingBy(mentorship -> mentorship.getOrganization().getId()));
		return ProgramActivity.heldIn(program.getId(), meetings, teams, mentorships);
	}

	/**
	 * Sessions per mentor and per team between {@code from} and {@code to}: inclusive days in the app's time zone,
	 * the current month when left out. Only meetings the mentor confirmed as held count, and a group session (one
	 * meeting row per team at the same start) counts once for its mentor.
	 */
	@Transactional(readOnly = true)
	public ProgramSessionsResponse sessions(UUID actorId, UUID programId, LocalDate from, LocalDate to) {
		Program program = peerProgram(actorId, programId);
		LocalDate first = firstDay(from);
		LocalDate last = lastDay(first, to);
		List<Meeting> held = heldSessionsIn(program, first, last);
		Set<UUID> heldTeams = new HashSet<>();
		held.forEach(meeting -> heldTeams.add(meeting.getOrganization().getId()));
		Map<UUID, String> teamEmails = heldTeams.isEmpty()
				? Map.of()
				: appUserRepository.findByOrganizationIdInOrderByFullNameAsc(heldTeams).stream()
						.collect(Collectors.groupingBy(
								user -> user.getOrganization().getId(),
								Collectors.mapping(AppUser::getEmail, Collectors.joining(", "))));
		ToIntFunction<Meeting> minutesOf = sessionMinutes.of(held);
		return new ProgramSessionsResponse(
				program.getId(),
				first,
				last,
				rows(held.stream().filter(meeting -> meeting.getMentor() != null).toList(),
						meeting -> meeting.getMentor().getId(),
						meeting -> meeting.getMentor().getFullName(),
						meeting -> meeting.getMentor().getEmail(),
						minutesOf),
				rows(held,
						meeting -> meeting.getOrganization().getId(),
						meeting -> meeting.getOrganization().getName(),
						meeting -> teamEmails.get(meeting.getOrganization().getId()),
						minutesOf));
	}

	/**
	 * The program's peer sessions that were called off and were to start between {@code from} and {@code to}: inclusive
	 * days in the app's time zone, the current month when left out. Other mentors' meetings are left out, as they are
	 * cancelled without a reason or a late flag. For the program's coordinators and admins only, as the canceller's
	 * note is among them.
	 */
	@Transactional(readOnly = true)
	public ProgramCancelledSessionsResponse cancelledSessions(UUID actorId, UUID programId, LocalDate from,
			LocalDate to) {
		Program program = peerProgram(actorId, programId);
		LocalDate first = firstDay(from);
		LocalDate last = lastDay(first, to);
		Set<UUID> teams = teamsOf(program);
		Set<UUID> everTeams = withFormerTeams(program, teams);
		List<Meeting> cancelled = everTeams.isEmpty()
				? List.of()
				: heldHere(program, teams, everTeams, meetingRepository
						.findByOrganizationIdInAndStatusAndScheduledAtGreaterThanEqualAndScheduledAtLessThanOrderByScheduledAtDesc(
								everTeams,
								MeetingStatus.CANCELLED,
								first.atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant(),
								last.plusDays(1).atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant()));
		return new ProgramCancelledSessionsResponse(program.getId(), first, last,
				cancelled.stream()
						.filter(ProgramReportService::isPeerSession)
						.map(ProgramReportService::cancelledRow)
						.toList());
	}

	private static boolean isPeerSession(Meeting meeting) {
		MentorshipRequest request = meeting.getMentorshipRequest();
		return request != null && PeerTopicCategory.fromText(request.getSupportArea()) != null;
	}

	private static ProgramCancelledSessionsResponse.Row cancelledRow(Meeting meeting) {
		MentorshipRequest request = meeting.getMentorshipRequest();
		return new ProgramCancelledSessionsResponse.Row(
				meeting.getId(),
				meeting.getScheduledAt(),
				meeting.getDurationMinutes() == null ? 0 : meeting.getDurationMinutes(),
				meeting.getMentor() == null ? null : meeting.getMentor().getFullName(),
				request == null ? null : request.getRequester().getFullName(),
				meeting.getCancelledAt(),
				meeting.getCancelledBy() == null ? null : meeting.getCancelledBy().getFullName(),
				meeting.getCancelCategory(),
				meeting.getCancelNote(),
				meeting.isCancelledLate());
	}

	static LocalDate firstDay(@Nullable LocalDate from) {
		return from != null ? from : LocalDate.now(MeetingSlotTimes.APP_ZONE).withDayOfMonth(1);
	}

	static LocalDate lastDay(LocalDate first, @Nullable LocalDate to) {
		LocalDate last = to != null ? to
				: LocalDate.now(MeetingSlotTimes.APP_ZONE).with(TemporalAdjusters.lastDayOfMonth());
		if (last.isBefore(first)) {
			throw new InvalidRequestException("The report cannot end before it starts.");
		}
		return last;
	}

	static List<ProgramSessionsResponse.Row> rows(
			List<Meeting> meetings,
			Function<Meeting, UUID> key,
			Function<Meeting, String> name,
			Function<Meeting, String> email,
			ToIntFunction<Meeting> minutesOf) {
		Map<UUID, List<Meeting>> groups = new LinkedHashMap<>();
		for (Meeting meeting : meetings) {
			groups.computeIfAbsent(key.apply(meeting), id -> new ArrayList<>()).add(meeting);
		}
		List<ProgramSessionsResponse.Row> rows = new ArrayList<>();
		groups.forEach((id, group) -> {
			Map<Instant, Integer> slots = new HashMap<>();
			for (Meeting meeting : group) {
				slots.merge(meeting.getScheduledAt(), minutesOf.applyAsInt(meeting), Math::max);
			}
			long days = slots.keySet().stream()
					.map(start -> start.atZone(MeetingSlotTimes.APP_ZONE).toLocalDate())
					.distinct()
					.count();
			int minutes = slots.values().stream().mapToInt(Integer::intValue).sum();
			Meeting any = group.get(0);
			rows.add(new ProgramSessionsResponse.Row(id, name.apply(any), email.apply(any), slots.size(), minutes,
					(int) days));
		});
		rows.sort(Comparator.comparing(ProgramSessionsResponse.Row::name, Comparator.nullsLast(TURKISH)));
		return rows;
	}

	/**
	 * The program's startups, and the personal teams of its students: a peer-mentoring student files sessions under a
	 * hidden team of one that never joins the program as a startup, but their sessions count with their own program.
	 */
	Set<UUID> teamsOf(Program program) {
		Set<UUID> teams = new HashSet<>();
		for (ProgramStartup startup : programStartupRepository.findByProgramIdOrderByCreatedAtAsc(program.getId())) {
			teams.add(startup.getOrganizationId());
		}
		for (AppUser student : appUserRepository.findPersonalTeamStudentsOfProgram(program.getId())) {
			teams.add(student.getOrganization().getId());
		}
		return teams;
	}

	static ProgramMeetingRatingsResponse summarize(UUID programId, int heldMeetings, List<MeetingFeedback> feedback) {
		List<Integer> sums = new ArrayList<>();
		List<Integer> counts = new ArrayList<>();
		List<Integer> distribution = new ArrayList<>(List.of(0, 0, 0, 0, 0));
		Set<UUID> ratedMeetings = new HashSet<>();
		int total = 0;
		int answers = 0;
		for (MeetingFeedback item : feedback) {
			ratedMeetings.add(item.getMeeting().getId());
			List<Integer> ratings = item.getRatings();
			for (int question = 0; question < ratings.size(); question++) {
				int rating = ratings.get(question);
				if (rating < 1 || rating > SCALE) {
					continue;
				}
				while (sums.size() <= question) {
					sums.add(0);
					counts.add(0);
				}
				sums.set(question, sums.get(question) + rating);
				counts.set(question, counts.get(question) + 1);
				distribution.set(rating - 1, distribution.get(rating - 1) + 1);
				total += rating;
				answers++;
			}
		}
		List<Double> questionAverages = new ArrayList<>();
		for (int question = 0; question < sums.size(); question++) {
			questionAverages
					.add(counts.get(question) == 0 ? null : round((double) sums.get(question) / counts.get(question)));
		}
		return new ProgramMeetingRatingsResponse(
				programId,
				heldMeetings,
				ratedMeetings.size(),
				feedback.size(),
				answers == 0 ? null : round((double) total / answers),
				questionAverages,
				distribution);
	}

	private static double round(double value) {
		return Math.round(value * 10) / 10.0;
	}

	/**
	 * The program's peer sessions starting in [first, last] (days in the app's time zone), whatever their status,
	 * latest
	 * first: the teams' meetings held in this program (see {@link #heldHere}) that were booked on a peer request.
	 */
	List<Meeting> peerSessionsIn(Program program, LocalDate first, LocalDate last) {
		Set<UUID> teams = teamsOf(program);
		Set<UUID> everTeams = withFormerTeams(program, teams);
		if (everTeams.isEmpty()) {
			return List.of();
		}
		return heldHere(program, teams, everTeams, meetingRepository
				.findByOrganizationIdInAndScheduledAtGreaterThanEqualAndScheduledAtLessThanOrderByScheduledAtDesc(
						everTeams,
						first.atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant(),
						last.plusDays(1).atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant()))
				.stream()
				.filter(ProgramReportService::isPeerSession)
				.toList();
	}

	/** One of the program's peer sessions, found by the same rule {@link #peerSessionsIn} lists them with. */
	Optional<Meeting> peerSession(Program program, UUID meetingId) {
		return meetingRepository.findById(meetingId)
				.filter(ProgramReportService::isPeerSession)
				.filter(meeting -> meeting.getScheduledAt() != null)
				.flatMap(meeting -> {
					LocalDate day = meeting.getScheduledAt().atZone(MeetingSlotTimes.APP_ZONE).toLocalDate();
					return peerSessionsIn(program, day, day).stream()
							.filter(listed -> listed.getId().equals(meetingId))
							.findFirst();
				});
	}

	/** A peer-mentoring screen: a semester coordinator who does not run Akran Mentörlüğü gets a 403. */
	Program peerProgram(UUID actorId, UUID programId) {
		Program program = programService.requireManagedProgram(actorId, programId);
		programService.requireAssigned(actorId, program, ProgramFeature.PEER_MENTORING);
		return program;
	}
}
