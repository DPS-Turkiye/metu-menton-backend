package com.dps.teknokent.service;

import java.text.Collator;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.ParticipantActivityFilter;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramParticipantRole;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.MentorLoad;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.MentoringActivity;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.ParticipantRow;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.RequestCounts;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.SessionCounts;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.Summary;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.InstitutionPerson;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.InstitutionPersonRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.TextUtils;

/**
 * Per-participant statistics for a peer-mentoring program: who is enrolled, what each person has done in Menton
 * (requests, scheduled/held/cancelled sessions, held minutes, last held session), and each peer mentor's load.
 */
@Service
public class ProgramStatisticsService {

	private static final Set<MentorshipStatus> ONGOING_MENTORSHIP = Set.of(
			MentorshipStatus.PLANNED, MentorshipStatus.ACTIVE, MentorshipStatus.PAUSED);
	private static final MentoringActivity NO_MENTORING = new MentoringActivity(0, 0);
	private static final Collator TURKISH = Collator.getInstance(Locale.forLanguageTag("tr"));

	private final ProgramReportService programReportService;
	private final AppUserRepository appUserRepository;
	private final ProgramMentorRepository programMentorRepository;
	private final MentorProfileRepository mentorProfileRepository;
	private final InstitutionPersonRepository institutionPersonRepository;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MentorshipRepository mentorshipRepository;
	private final MeetingRepository meetingRepository;
	private final SessionMinutes sessionMinutes;
	private final Clock clock;

	@Autowired
	public ProgramStatisticsService(
			ProgramReportService programReportService,
			AppUserRepository appUserRepository,
			ProgramMentorRepository programMentorRepository,
			MentorProfileRepository mentorProfileRepository,
			InstitutionPersonRepository institutionPersonRepository,
			MentorshipRequestRepository mentorshipRequestRepository,
			MentorshipRepository mentorshipRepository,
			MeetingRepository meetingRepository,
			SessionMinutes sessionMinutes) {
		this(programReportService, appUserRepository, programMentorRepository, mentorProfileRepository,
				institutionPersonRepository, mentorshipRequestRepository, mentorshipRepository, meetingRepository,
				sessionMinutes, Clock.systemUTC());
	}

	ProgramStatisticsService(
			ProgramReportService programReportService,
			AppUserRepository appUserRepository,
			ProgramMentorRepository programMentorRepository,
			MentorProfileRepository mentorProfileRepository,
			InstitutionPersonRepository institutionPersonRepository,
			MentorshipRequestRepository mentorshipRequestRepository,
			MentorshipRepository mentorshipRepository,
			MeetingRepository meetingRepository,
			SessionMinutes sessionMinutes,
			Clock clock) {
		this.programReportService = programReportService;
		this.appUserRepository = appUserRepository;
		this.programMentorRepository = programMentorRepository;
		this.mentorProfileRepository = mentorProfileRepository;
		this.institutionPersonRepository = institutionPersonRepository;
		this.mentorshipRequestRepository = mentorshipRequestRepository;
		this.mentorshipRepository = mentorshipRepository;
		this.meetingRepository = meetingRepository;
		this.sessionMinutes = sessionMinutes;
		this.clock = clock;
	}

	/** Current calendar day in Istanbul time, used for export filenames. */
	public LocalDate today() {
		return LocalDate.now(clock.withZone(MeetingSlotTimes.APP_ZONE));
	}

	/**
	 * Enrolled participants and their activity in {@code programId}. Coordinators read only their own assigned
	 * peer-mentoring programs; admins read any peer-mentoring program.
	 */
	@Transactional(readOnly = true)
	public ProgramStatisticsResponse statistics(UUID actorId, UUID programId) {
		Program program = programReportService.requireNamedReportReader(actorId, programId);
		Set<UUID> acceptedMentorIds = acceptedMentorIds(program.getId());
		Map<UUID, AppUser> participants = enrolledParticipants(program.getId(), acceptedMentorIds);
		if (participants.isEmpty()) {
			return new ProgramStatisticsResponse(
					program.getId(),
					new Summary(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
					List.of());
		}

		Map<UUID, MentorProfile> mentorProfiles = mentorProfilesOf(participants.values().stream()
				.filter(user -> isPeerMentor(user, acceptedMentorIds))
				.map(AppUser::getId)
				.collect(Collectors.toCollection(LinkedHashSet::new)));
		Map<UUID, String> departments = departmentsOf(participants.keySet(), mentorProfiles);
		RequestActivity requests = requestActivity(program.getId(), participants.keySet());
		List<Meeting> programMeetings = meetingsOf(program);
		Map<UUID, List<UUID>> membersByOrg = membersByOrg(participants);
		Map<UUID, List<Meeting>> meetingsByParticipant = attributeMeetings(programMeetings, participants,
				membersByOrg);
		Map<UUID, MentoringActivity> mentoring = mentoringActivity(programMeetings, participants, membersByOrg);
		ToIntFunction<Meeting> minutesOf = sessionMinutes.of(programMeetings);
		Instant now = clock.instant();

		Collator turkishOrder = (Collator) TURKISH.clone();
		List<ParticipantRow> rows = participants.values().stream()
				.map(person -> row(person, isPeerMentor(person, acceptedMentorIds), departments.get(person.getId()),
						mentorProfiles.get(person.getId()), requests,
						summarizeSessions(meetingsByParticipant.getOrDefault(person.getId(), List.of()), false,
								minutesOf, now),
						mentoring.getOrDefault(person.getId(), NO_MENTORING)))
				.sorted(Comparator.comparing(ParticipantRow::fullName, Comparator.nullsLast(turkishOrder))
						.thenComparing(ParticipantRow::userId))
				.toList();
		return new ProgramStatisticsResponse(program.getId(),
				summaryOf(rows, requests.total().toCounts(),
						summarizeSessions(programMeetings, true, minutesOf, now).counts()),
				rows);
	}

	/**
	 * {@link #statistics} narrowed to one role (all when {@code null}) and one activity filter, so a download holds the
	 * people the coordinator is looking at. The summary stays the whole program's.
	 */
	@Transactional(readOnly = true)
	public ProgramStatisticsResponse filteredStatistics(
			UUID actorId,
			UUID programId,
			@Nullable ProgramParticipantRole role,
			ParticipantActivityFilter activity) {
		ProgramStatisticsResponse full = statistics(actorId, programId);
		return new ProgramStatisticsResponse(full.programId(), full.summary(), full.participants().stream()
				.filter(row -> matches(row, role, activity))
				.toList());
	}

	/**
	 * The web app's activity pills apply the same rule to the list on screen; keep the two in step. Only peer mentors
	 * can give mentoring, so {@code NOT_GIVING} never lists a student.
	 */
	static boolean matches(ParticipantRow row, @Nullable ProgramParticipantRole role,
			ParticipantActivityFilter activity) {
		if (role != null && row.role() != role) {
			return false;
		}
		MentoringActivity mentoring = row.mentoring();
		return switch (activity) {
		case ALL -> true;
		case NOT_TAKING -> mentoring.sessionsTaken() == 0;
		case NOT_GIVING -> row.role() == ProgramParticipantRole.PEER_MENTOR && mentoring.sessionsGiven() == 0;
		case NEITHER -> mentoring.sessionsTaken() == 0 && mentoring.sessionsGiven() == 0;
		};
	}

	private Map<UUID, MentorProfile> mentorProfilesOf(Set<UUID> peerMentorIds) {
		return peerMentorIds.isEmpty()
				? Map.of()
				: mentorProfileRepository.findAllById(peerMentorIds).stream()
						.collect(Collectors.toMap(MentorProfile::getId, Function.identity()));
	}

	/**
	 * The program's requests: all of them in {@code total}, so the summary covers the same people as its session
	 * totals, those who have left included; per requester and per mentor only those of today's participants.
	 */
	private RequestActivity requestActivity(UUID programId, Set<UUID> participantIds) {
		MentorTeams teams = mentorTeams(programId);
		RequestAccumulator total = new RequestAccumulator();
		Map<UUID, RequestAccumulator> byRequester = new HashMap<>();
		Map<UUID, Set<UUID>> activeMenteesByMentor = new HashMap<>();
		teams.ongoing().forEach((mentorId, orgs) -> activeMenteesByMentor.put(mentorId, new HashSet<>(orgs)));
		Map<UUID, Integer> openIncomingByMentor = new HashMap<>();
		for (MentorshipRequest request : mentorshipRequestRepository.findByProgramId(programId)) {
			total.add(request);
			UUID requesterId = request.getRequester().getId();
			if (!participantIds.contains(requesterId)) {
				continue;
			}
			byRequester.computeIfAbsent(requesterId, id -> new RequestAccumulator()).add(request);

			UUID mentorId = request.getMentor().getId();
			if (request.getStatus() == MentorshipRequestStatus.ACCEPTED) {
				if (teams.stillWith(mentorId, request.getOrganization().getId())) {
					activeMenteesByMentor.computeIfAbsent(mentorId, id -> new HashSet<>())
							.add(request.getOrganization().getId());
				}
			} else if (request.getStatus().isOpen()) {
				openIncomingByMentor.merge(mentorId, 1, Integer::sum);
			}
		}
		return new RequestActivity(total, byRequester, activeMenteesByMentor, openIncomingByMentor);
	}

	/** Each mentor's teams in the program's mentorships, split into the ongoing ones and the ended ones. */
	private MentorTeams mentorTeams(UUID programId) {
		Map<UUID, Set<UUID>> ongoing = new HashMap<>();
		Map<UUID, Set<UUID>> ended = new HashMap<>();
		for (Mentorship mentorship : mentorshipRepository.findByProgramId(programId)) {
			Map<UUID, Set<UUID>> side = ONGOING_MENTORSHIP.contains(mentorship.getStatus()) ? ongoing : ended;
			side.computeIfAbsent(mentorship.getMentor().getId(), id -> new HashSet<>())
					.add(mentorship.getOrganization().getId());
		}
		return new MentorTeams(ongoing, ended);
	}

	private static ParticipantRow row(
			AppUser person,
			boolean peerMentor,
			@Nullable String department,
			@Nullable MentorProfile profile,
			RequestActivity requests,
			SessionAggregation sessions,
			MentoringActivity mentoring) {
		UUID userId = person.getId();
		RequestAccumulator sent = requests.byRequester().get(userId);
		return new ParticipantRow(
				userId,
				person.getFullName(),
				person.getEmail(),
				department,
				peerMentor ? ProgramParticipantRole.PEER_MENTOR : ProgramParticipantRole.STUDENT,
				sent == null ? new RequestCounts(0, 0, 0, 0, 0) : sent.toCounts(),
				sessions.counts(),
				mentoring,
				sessions.lastHeldAt(),
				peerMentor ? buildMentorLoad(userId, profile, requests) : null);
	}

	/**
	 * People are today's participants; requests and sessions are everything that happened in the program, those of
	 * people who have since left included, so they can be more than the rows add up to.
	 */
	private static Summary summaryOf(List<ParticipantRow> rows, RequestCounts programRequests,
			SessionCounts programSessions) {
		int peerMentors = (int) rows.stream()
				.filter(row -> row.role() == ProgramParticipantRole.PEER_MENTOR)
				.count();
		return new Summary(
				rows.size(),
				rows.size() - peerMentors,
				peerMentors,
				programRequests.sent(),
				programRequests.accepted(),
				programRequests.declined(),
				programRequests.open(),
				programRequests.handMatched(),
				programSessions.scheduled(),
				programSessions.held(),
				programSessions.cancelled(),
				programSessions.minutes());
	}

	private Set<UUID> acceptedMentorIds(UUID programId) {
		return programMentorRepository.findByProgramIdOrderByCreatedAtAsc(programId).stream()
				.filter(membership -> membership.getStatus() == ProgramMentorStatus.ACCEPTED)
				.map(ProgramMentor::getMentorId)
				.collect(Collectors.toCollection(LinkedHashSet::new));
	}

	private Map<UUID, AppUser> enrolledParticipants(UUID programId, Set<UUID> acceptedMentorIds) {
		Map<UUID, AppUser> people = new LinkedHashMap<>();
		appUserRepository.findByProgramIdAndPermissionAndStatusOrderByCreatedAtAsc(
				programId, UserRole.MENTEE, UserAccountStatus.APPROVED)
				.forEach(student -> people.put(student.getId(), student));
		List<UUID> missingMentorIds = acceptedMentorIds.stream()
				.filter(id -> !people.containsKey(id))
				.toList();
		if (!missingMentorIds.isEmpty()) {
			appUserRepository.findAllById(missingMentorIds).stream()
					.filter(user -> user.getStatus() == UserAccountStatus.APPROVED)
					.forEach(mentor -> people.putIfAbsent(mentor.getId(), mentor));
		}
		return people;
	}

	private static boolean isPeerMentor(AppUser person, Set<UUID> acceptedMentorIds) {
		return acceptedMentorIds.contains(person.getId()) && person.has(UserRole.MENTOR);
	}

	private Map<UUID, String> departmentsOf(Collection<UUID> userIds, Map<UUID, MentorProfile> mentorProfiles) {
		Map<UUID, InstitutionPerson> latestRecords = new HashMap<>();
		for (InstitutionPerson record : institutionPersonRepository.findByUserIdIn(userIds)) {
			if (record.getUser() != null) {
				latestRecords.merge(record.getUser().getId(), record, InstitutionPerson::newer);
			}
		}
		Map<UUID, String> departments = new HashMap<>();
		for (UUID userId : userIds) {
			InstitutionPerson record = latestRecords.get(userId);
			@Nullable
			String department = record == null ? null : TextUtils.normalizeOptional(record.getDepartmentName());
			if (department == null) {
				MentorProfile profile = mentorProfiles.get(userId);
				department = profile == null ? null : TextUtils.normalizeOptional(profile.getDepartment());
			}
			if (department != null) {
				departments.put(userId, department);
			}
		}
		return departments;
	}

	private List<Meeting> meetingsOf(Program program) {
		Set<UUID> teams = programReportService.teamsOf(program);
		Set<UUID> everTeams = programReportService.withFormerTeams(program, teams);
		if (everTeams.isEmpty()) {
			return List.of();
		}
		List<Meeting> loaded = meetingRepository.findWithParticipantsByOrganizationIdIn(everTeams);
		return programReportService.heldHere(program, teams, everTeams, loaded);
	}

	private static Map<UUID, List<UUID>> membersByOrg(Map<UUID, AppUser> participants) {
		Map<UUID, List<UUID>> usersByOrg = new HashMap<>();
		for (AppUser person : participants.values()) {
			if (person.getOrganization() != null) {
				usersByOrg.computeIfAbsent(person.getOrganization().getId(), id -> new ArrayList<>())
						.add(person.getId());
			}
		}
		return usersByOrg;
	}

	/** The participants on the mentee side: the requester, or the team's members for a session with no request. */
	private static List<UUID> menteesOf(
			Meeting meeting, Map<UUID, AppUser> participants, Map<UUID, List<UUID>> membersByOrg) {
		MentorshipRequest request = meeting.getMentorshipRequest();
		if (request != null && request.getRequester() != null) {
			UUID requesterId = request.getRequester().getId();
			return participants.containsKey(requesterId) ? List.of(requesterId) : List.of();
		}
		return meeting.getOrganization() == null
				? List.of()
				: membersByOrg.getOrDefault(meeting.getOrganization().getId(), List.of());
	}

	private static Map<UUID, List<Meeting>> attributeMeetings(
			List<Meeting> meetings, Map<UUID, AppUser> participants, Map<UUID, List<UUID>> membersByOrg) {
		Map<UUID, Map<UUID, Meeting>> byUser = new HashMap<>();
		for (Meeting meeting : meetings) {
			if (meeting.getMentor() != null) {
				UUID mentorId = meeting.getMentor().getId();
				if (participants.containsKey(mentorId)) {
					byUser.computeIfAbsent(mentorId, id -> new LinkedHashMap<>()).put(meeting.getId(), meeting);
				}
			}
			for (UUID menteeId : menteesOf(meeting, participants, membersByOrg)) {
				byUser.computeIfAbsent(menteeId, id -> new LinkedHashMap<>()).put(meeting.getId(), meeting);
			}
		}
		Map<UUID, List<Meeting>> result = new HashMap<>();
		byUser.forEach((userId, userMeetings) -> result.put(userId, List.copyOf(userMeetings.values())));
		return result;
	}

	/**
	 * Each participant's booked sessions as the mentee and as the mentor, one per start time on each side. A booking
	 * counts whether it was held, is still to come or is past and not yet marked (nobody may have marked it yet);
	 * cancelled sessions and those marked "Gelmedi" do not.
	 */
	static Map<UUID, MentoringActivity> mentoringActivity(
			List<Meeting> meetings, Map<UUID, AppUser> participants, Map<UUID, List<UUID>> membersByOrg) {
		Map<UUID, Set<Object>> taken = new HashMap<>();
		Map<UUID, Set<Object>> given = new HashMap<>();
		for (Meeting meeting : meetings) {
			if (meeting.getStatus() == MeetingStatus.CANCELLED || meeting.getNoShowAt() != null) {
				continue;
			}
			Object slot = slotKey(meeting, false);
			UUID mentorId = meeting.getMentor() == null ? null : meeting.getMentor().getId();
			if (mentorId != null && participants.containsKey(mentorId)) {
				given.computeIfAbsent(mentorId, id -> new HashSet<>()).add(slot);
			}
			for (UUID menteeId : menteesOf(meeting, participants, membersByOrg)) {
				if (!menteeId.equals(mentorId)) {
					taken.computeIfAbsent(menteeId, id -> new HashSet<>()).add(slot);
				}
			}
		}
		Map<UUID, MentoringActivity> result = new HashMap<>();
		for (UUID userId : participants.keySet()) {
			int sessionsTaken = taken.getOrDefault(userId, Set.of()).size();
			int sessionsGiven = given.getOrDefault(userId, Set.of()).size();
			if (sessionsTaken > 0 || sessionsGiven > 0) {
				result.put(userId, new MentoringActivity(sessionsTaken, sessionsGiven));
			}
		}
		return result;
	}

	/**
	 * Aggregates scheduled, held and cancelled sessions plus held minutes and latest held session.
	 * Held and scheduled slots deduplicate by start time (and mentor for program-wide totals) with {@code Math::max}
	 * duration, matching {@code ProgramReportService.rows} so totals never contradict {@code /sessions}. Cancelled
	 * sessions count one per meeting, as {@code /cancelled-sessions} lists them, so a slot that is cancelled, booked
	 * again and cancelled again counts twice. Scheduled means still to come: a session whose time has passed and
	 * that the mentor never confirmed is not counted anywhere.
	 */
	static SessionAggregation summarizeSessions(List<Meeting> meetings, boolean programWide,
			ToIntFunction<Meeting> minutesOf, Instant now) {
		Map<Object, Integer> heldSlots = new HashMap<>();
		Set<Object> scheduledSlots = new HashSet<>();
		int cancelled = 0;
		Instant lastHeldAt = null;

		for (Meeting meeting : meetings) {
			if (meeting.getStatus() == MeetingStatus.CANCELLED) {
				cancelled++;
				continue;
			}
			Object slotKey = slotKey(meeting, programWide);
			if (meeting.getHeldConfirmedAt() != null) {
				heldSlots.merge(slotKey, minutesOf.applyAsInt(meeting), Math::max);
				Instant at = meeting.getScheduledAt();
				if (at != null && (lastHeldAt == null || at.isAfter(lastHeldAt))) {
					lastHeldAt = at;
				}
			} else if (isUpcoming(meeting, now)) {
				scheduledSlots.add(slotKey);
			}
		}

		scheduledSlots.removeAll(heldSlots.keySet());
		int totalMinutes = heldSlots.values().stream().mapToInt(Integer::intValue).sum();
		return new SessionAggregation(
				new SessionCounts(scheduledSlots.size(), heldSlots.size(), cancelled, totalMinutes),
				lastHeldAt);
	}

	private static boolean isUpcoming(Meeting meeting, Instant now) {
		return meeting.getStatus() == MeetingStatus.SCHEDULED
				&& meeting.getScheduledAt() != null
				&& meeting.getScheduledAt().isAfter(now);
	}

	private static Object slotKey(Meeting meeting, boolean programWide) {
		Instant at = meeting.getScheduledAt();
		if (at == null) {
			return meeting.getId();
		}
		if (!programWide) {
			return at;
		}
		UUID mentorId = meeting.getMentor() == null ? null : meeting.getMentor().getId();
		return mentorId == null ? meeting.getId() : new MentorSlot(mentorId, at);
	}

	private static MentorLoad buildMentorLoad(UUID mentorId, @Nullable MentorProfile profile,
			RequestActivity requests) {
		int activeMentees = requests.activeMenteesByMentor().getOrDefault(mentorId, Set.of()).size();
		@Nullable
		Integer capacity = profile == null ? null : profile.getMenteeCapacity();
		int openIncoming = requests.openIncomingByMentor().getOrDefault(mentorId, 0);
		boolean accepting = profile == null || profile.isAcceptingRequests();
		return new MentorLoad(activeMentees, capacity, openIncoming, accepting);
	}

	record SessionAggregation(SessionCounts counts, @Nullable Instant lastHeldAt) {
	}

	private record MentorSlot(UUID mentorId, Instant scheduledAt) {
	}

	private record RequestActivity(
			RequestAccumulator total,
			Map<UUID, RequestAccumulator> byRequester,
			Map<UUID, Set<UUID>> activeMenteesByMentor,
			Map<UUID, Integer> openIncomingByMentor) {
	}

	private record MentorTeams(Map<UUID, Set<UUID>> ongoing, Map<UUID, Set<UUID>> ended) {

		/** An accepted request still counts for the mentor unless its only mentorship with that team has ended. */
		boolean stillWith(UUID mentorId, UUID organizationId) {
			return ongoing.getOrDefault(mentorId, Set.of()).contains(organizationId)
					|| !ended.getOrDefault(mentorId, Set.of()).contains(organizationId);
		}
	}

	/**
	 * Tallies a participant's sent requests. {@code CANCELLED} can only be reached from {@code ACCEPTED}
	 * ({@code PeerCancellationService.cancelMentoring}), so an accepted-then-ended mentoring stays counted in
	 * {@code accepted} as well as {@code sent}; {@code WITHDRAWN} sits only in {@code sent}. A coordinator's hand
	 * match was never sent by the student, so it sits only in {@code handMatched}.
	 */
	private static final class RequestAccumulator {
		private int sent;
		private int accepted;
		private int declined;
		private int open;
		private int handMatched;

		void add(MentorshipRequest request) {
			if (request.getMatchedBy() != null) {
				handMatched++;
				return;
			}
			MentorshipRequestStatus status = request.getStatus();
			sent++;
			if (status == MentorshipRequestStatus.ACCEPTED || status == MentorshipRequestStatus.CANCELLED) {
				accepted++;
			} else if (status == MentorshipRequestStatus.DECLINED) {
				declined++;
			} else if (status.isOpen()) {
				open++;
			}
		}

		RequestCounts toCounts() {
			return new RequestCounts(sent, accepted, declined, open, handMatched);
		}
	}
}
