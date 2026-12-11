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
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramParticipantRole;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.MentorLoad;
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
	private static final Collator TURKISH = Collator.getInstance(Locale.forLanguageTag("tr"));

	private final ProgramReportService programReportService;
	private final AppUserRepository appUserRepository;
	private final ProgramMentorRepository programMentorRepository;
	private final MentorProfileRepository mentorProfileRepository;
	private final InstitutionPersonRepository institutionPersonRepository;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MentorshipRepository mentorshipRepository;
	private final MeetingRepository meetingRepository;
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
			MeetingRepository meetingRepository) {
		this(programReportService, appUserRepository, programMentorRepository, mentorProfileRepository,
				institutionPersonRepository, mentorshipRequestRepository, mentorshipRepository, meetingRepository,
				Clock.systemUTC());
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
			Clock clock) {
		this.programReportService = programReportService;
		this.appUserRepository = appUserRepository;
		this.programMentorRepository = programMentorRepository;
		this.mentorProfileRepository = mentorProfileRepository;
		this.institutionPersonRepository = institutionPersonRepository;
		this.mentorshipRequestRepository = mentorshipRequestRepository;
		this.mentorshipRepository = mentorshipRepository;
		this.meetingRepository = meetingRepository;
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
		Program program = programReportService.requireStatisticsReader(actorId, programId);
		Set<UUID> acceptedMentorIds = acceptedMentorIds(program.getId());
		Map<UUID, AppUser> participants = enrolledParticipants(program.getId(), acceptedMentorIds);
		if (participants.isEmpty()) {
			return new ProgramStatisticsResponse(
					program.getId(),
					new Summary(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
					List.of());
		}

		Set<UUID> peerMentorIds = participants.values().stream()
				.filter(user -> isPeerMentor(user, acceptedMentorIds))
				.map(AppUser::getId)
				.collect(Collectors.toCollection(LinkedHashSet::new));
		Map<UUID, MentorProfile> mentorProfiles = peerMentorIds.isEmpty()
				? Map.of()
				: mentorProfileRepository.findAllById(peerMentorIds).stream()
						.collect(Collectors.toMap(MentorProfile::getId, Function.identity()));
		Map<UUID, String> departments = departmentsOf(participants.keySet(), mentorProfiles);

		Map<UUID, Set<UUID>> ongoingMenteesByMentor = new HashMap<>();
		Map<UUID, Set<UUID>> endedMenteesByMentor = new HashMap<>();
		for (Mentorship mentorship : mentorshipRepository.findByProgramId(program.getId())) {
			UUID mentorId = mentorship.getMentor().getId();
			UUID orgId = mentorship.getOrganization().getId();
			if (ONGOING_MENTORSHIP.contains(mentorship.getStatus())) {
				ongoingMenteesByMentor.computeIfAbsent(mentorId, id -> new HashSet<>()).add(orgId);
			} else {
				endedMenteesByMentor.computeIfAbsent(mentorId, id -> new HashSet<>()).add(orgId);
			}
		}

		List<MentorshipRequest> requests = mentorshipRequestRepository.findByProgramId(program.getId());
		Map<UUID, RequestAccumulator> requestsByRequester = new HashMap<>();
		Map<UUID, Set<UUID>> activeMenteesByMentor = new HashMap<>();
		ongoingMenteesByMentor.forEach((mentorId, orgs) -> activeMenteesByMentor.put(mentorId, new HashSet<>(orgs)));
		Map<UUID, Integer> openIncomingByMentor = new HashMap<>();
		for (MentorshipRequest request : requests) {
			UUID requesterId = request.getRequester().getId();
			if (!participants.containsKey(requesterId)) {
				continue;
			}
			requestsByRequester.computeIfAbsent(requesterId, id -> new RequestAccumulator()).add(request.getStatus());

			UUID mentorId = request.getMentor().getId();
			UUID orgId = request.getOrganization().getId();
			if (request.getStatus() == MentorshipRequestStatus.ACCEPTED) {
				Set<UUID> ongoing = ongoingMenteesByMentor.getOrDefault(mentorId, Set.of());
				Set<UUID> ended = endedMenteesByMentor.getOrDefault(mentorId, Set.of());
				if (ongoing.contains(orgId) || !ended.contains(orgId)) {
					activeMenteesByMentor.computeIfAbsent(mentorId, id -> new HashSet<>()).add(orgId);
				}
			} else if (request.getStatus().isOpen()) {
				openIncomingByMentor.merge(mentorId, 1, Integer::sum);
			}
		}

		List<Meeting> programMeetings = meetingsOf(program);
		Map<UUID, List<Meeting>> meetingsByParticipant = attributeMeetings(programMeetings, participants);

		List<ParticipantRow> rows = new ArrayList<>(participants.size());
		int studentCount = 0;
		int peerMentorCount = 0;
		int totalSent = 0;
		int totalAccepted = 0;
		int totalDeclined = 0;
		int totalOpen = 0;

		for (AppUser person : participants.values()) {
			UUID userId = person.getId();
			boolean peerMentor = peerMentorIds.contains(userId);
			if (peerMentor) {
				peerMentorCount++;
			} else {
				studentCount++;
			}
			RequestAccumulator req = requestsByRequester.get(userId);
			RequestCounts requestCounts = req == null ? new RequestCounts(0, 0, 0, 0) : req.toCounts();
			totalSent += requestCounts.sent();
			totalAccepted += requestCounts.accepted();
			totalDeclined += requestCounts.declined();
			totalOpen += requestCounts.open();

			SessionAggregation sessionAgg = summarizeSessions(
					meetingsByParticipant.getOrDefault(userId, List.of()), false);
			MentorLoad mentorLoad = peerMentor
					? buildMentorLoad(userId, mentorProfiles.get(userId), activeMenteesByMentor, openIncomingByMentor)
					: null;

			rows.add(new ParticipantRow(
					userId,
					person.getFullName(),
					person.getEmail(),
					departments.get(userId),
					peerMentor ? ProgramParticipantRole.PEER_MENTOR : ProgramParticipantRole.STUDENT,
					requestCounts,
					sessionAgg.counts(),
					sessionAgg.lastHeldAt(),
					mentorLoad));
		}

		Collator turkishOrder = (Collator) TURKISH.clone();
		rows.sort(Comparator.comparing(ParticipantRow::fullName, Comparator.nullsLast(turkishOrder))
				.thenComparing(ParticipantRow::userId));

		SessionAggregation programSessionSummary = summarizeSessions(programMeetings, true);
		Summary summary = new Summary(
				rows.size(),
				studentCount,
				peerMentorCount,
				totalSent,
				totalAccepted,
				totalDeclined,
				totalOpen,
				programSessionSummary.counts().scheduled(),
				programSessionSummary.counts().held(),
				programSessionSummary.counts().cancelled(),
				programSessionSummary.counts().minutes());
		return new ProgramStatisticsResponse(program.getId(), summary, rows);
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
				latestRecords.merge(record.getUser().getId(), record, ProgramStatisticsService::newerRecord);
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

	private static InstitutionPerson newerRecord(InstitutionPerson a, InstitutionPerson b) {
		int bySync = a.getSyncedAt().compareTo(b.getSyncedAt());
		if (bySync != 0) {
			return bySync > 0 ? a : b;
		}
		return a.getId().compareTo(b.getId()) >= 0 ? a : b;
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

	private static Map<UUID, List<Meeting>> attributeMeetings(
			List<Meeting> meetings, Map<UUID, AppUser> participants) {
		Map<UUID, List<UUID>> usersByOrg = new HashMap<>();
		for (AppUser person : participants.values()) {
			if (person.getOrganization() != null) {
				usersByOrg.computeIfAbsent(person.getOrganization().getId(), id -> new ArrayList<>())
						.add(person.getId());
			}
		}
		Map<UUID, Map<UUID, Meeting>> byUser = new HashMap<>();
		for (Meeting meeting : meetings) {
			if (meeting.getMentor() != null) {
				UUID mentorId = meeting.getMentor().getId();
				if (participants.containsKey(mentorId)) {
					byUser.computeIfAbsent(mentorId, id -> new LinkedHashMap<>()).put(meeting.getId(), meeting);
				}
			}
			MentorshipRequest request = meeting.getMentorshipRequest();
			if (request != null && request.getRequester() != null) {
				UUID requesterId = request.getRequester().getId();
				if (participants.containsKey(requesterId)) {
					byUser.computeIfAbsent(requesterId, id -> new LinkedHashMap<>()).put(meeting.getId(), meeting);
				}
			} else if (meeting.getOrganization() != null) {
				for (UUID memberId : usersByOrg.getOrDefault(meeting.getOrganization().getId(), List.of())) {
					byUser.computeIfAbsent(memberId, id -> new LinkedHashMap<>()).put(meeting.getId(), meeting);
				}
			}
		}
		Map<UUID, List<Meeting>> result = new HashMap<>();
		byUser.forEach((userId, userMeetings) -> result.put(userId, List.copyOf(userMeetings.values())));
		return result;
	}

	/**
	 * Aggregates scheduled, held and cancelled sessions plus held minutes and latest held session.
	 * Held and scheduled slots deduplicate by start time (and mentor for program-wide totals) with {@code Math::max}
	 * duration, matching {@code ProgramReportService.rows} so totals never contradict {@code /sessions}. Cancelled
	 * sessions count one per meeting, as {@code /cancelled-sessions} lists them, so a slot that is cancelled, booked
	 * again and cancelled again counts twice.
	 */
	static SessionAggregation summarizeSessions(List<Meeting> meetings, boolean programWide) {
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
				int minutes = meeting.getDurationMinutes() == null ? 0 : meeting.getDurationMinutes();
				heldSlots.merge(slotKey, minutes, Math::max);
				Instant at = meeting.getScheduledAt();
				if (at != null && (lastHeldAt == null || at.isAfter(lastHeldAt))) {
					lastHeldAt = at;
				}
			} else if (meeting.getStatus() == MeetingStatus.SCHEDULED) {
				scheduledSlots.add(slotKey);
			}
		}

		scheduledSlots.removeAll(heldSlots.keySet());
		int totalMinutes = heldSlots.values().stream().mapToInt(Integer::intValue).sum();
		return new SessionAggregation(
				new SessionCounts(scheduledSlots.size(), heldSlots.size(), cancelled, totalMinutes),
				lastHeldAt);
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

	private static MentorLoad buildMentorLoad(
			UUID mentorId,
			@Nullable MentorProfile profile,
			Map<UUID, Set<UUID>> activeMenteesByMentor,
			Map<UUID, Integer> openIncomingByMentor) {
		int activeMentees = activeMenteesByMentor.getOrDefault(mentorId, Set.of()).size();
		@Nullable
		Integer capacity = profile == null ? null : profile.getMenteeCapacity();
		int openIncoming = openIncomingByMentor.getOrDefault(mentorId, 0);
		boolean accepting = profile == null || profile.isAcceptingRequests();
		return new MentorLoad(activeMentees, capacity, openIncoming, accepting);
	}

	record SessionAggregation(SessionCounts counts, @Nullable Instant lastHeldAt) {
	}

	private record MentorSlot(UUID mentorId, Instant scheduledAt) {
	}

	/**
	 * Tallies a participant's sent requests. {@code CANCELLED} can only be reached from {@code ACCEPTED}
	 * ({@code PeerCancellationService.cancelMentoring}), so an accepted-then-ended mentoring stays counted in
	 * {@code accepted} as well as {@code sent}; {@code WITHDRAWN} sits only in {@code sent}.
	 */
	private static final class RequestAccumulator {
		private int sent;
		private int accepted;
		private int declined;
		private int open;

		void add(MentorshipRequestStatus status) {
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
			return new RequestCounts(sent, accepted, declined, open);
		}
	}
}
