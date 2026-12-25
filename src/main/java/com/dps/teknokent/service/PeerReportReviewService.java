package com.dps.teknokent.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.PeerReportKind;
import com.dps.teknokent.domain.PeerReportStatus;
import com.dps.teknokent.domain.PeerSessionReportState;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.PeerReviewQueueItemResponse;
import com.dps.teknokent.dto.responses.PeerReviewedReportResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.PeerDailyReport;
import com.dps.teknokent.entity.PeerMeetingReport;
import com.dps.teknokent.entity.PeerReportReview;
import com.dps.teknokent.entity.PeerWeeklyReport;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.PeerDailyReportRepository;
import com.dps.teknokent.repository.PeerMeetingReportRepository;
import com.dps.teknokent.repository.PeerWeeklyReportRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.ProgramCoordination;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * The coordinator's side of the peer-mentor reports (Arya, 14 Nov): only the weekly summary is reviewed. Its approval
 * covers the week's daily and meeting reports; a summary nobody decided on within seven days counts as approved
 * ({@link PeerReportStatuses}). Coordinators of a peer program (and admins) read its sent reports, never a draft and
 * never their own; a report outside the reviewer's programs is not found.
 */
@Service
@RequiredArgsConstructor
public class PeerReportReviewService {

	/** What a reviewer may open: sent and not back with its mentor. */
	private static final Set<PeerReportStatus> READABLE = EnumSet.of(PeerReportStatus.IN_REVIEW,
			PeerReportStatus.APPROVED);

	/** What a weekly summary can be stored as once sent (a list's candidates). */
	private static final Set<PeerReportStatus> SENT = EnumSet.of(PeerReportStatus.IN_REVIEW,
			PeerReportStatus.APPROVED, PeerReportStatus.REVISION_REQUESTED);

	private final DomainLookupService domainLookupService;
	private final ProgramRepository programRepository;
	private final ProgramCoordinatorRepository programCoordinatorRepository;
	private final AppUserRepository userRepository;
	private final MeetingRepository meetingRepository;
	private final PeerMeetingReportRepository meetingReportRepository;
	private final PeerDailyReportRepository dailyReportRepository;
	private final PeerWeeklyReportRepository weeklyReportRepository;
	private final PeerMeetingReportService meetingReports;
	private final PeerDailyReportService dailyReports;
	private final PeerWeeklyReportService weeklyReports;
	private final PeerReportCalendar calendar;
	private final PeerReportStatuses statuses;
	private final PeerReportAccess access;
	private final ProgramFeatureAccess featureAccess;

	/**
	 * The reviewer's list of weekly summaries, oldest sent first: by default those waiting for them (in review and not
	 * yet past the seven days). {@code status} filters by the status they show. {@code programId} narrows it to one of
	 * their programs; one they don't run gives an empty list, never someone else's reports.
	 */
	@Transactional(readOnly = true)
	public List<PeerReviewQueueItemResponse> queue(UUID actorId, UUID programId, PeerReportStatus status) {
		Reviewer reviewer = requireReviewer(actorId);
		PeerReportStatus shown = status == null ? PeerReportStatus.IN_REVIEW : status;
		if (!SENT.contains(shown) || (programId != null && !reviewer.mayReview(programId))) {
			return List.of();
		}
		// A week shows APPROVED when stored so or after seven days in review; the other states are stored as shown.
		Set<PeerReportStatus> stored = shown == PeerReportStatus.APPROVED
				? EnumSet.of(PeerReportStatus.IN_REVIEW, PeerReportStatus.APPROVED)
				: EnumSet.of(shown);
		List<PeerWeeklyReport> weeks = reviewer.admin() && programId == null
				? weeklyReportRepository.findByStatusInOrderBySubmittedAtAsc(stored)
				: weeklyReportRepository.findByProgramIdInAndStatusInOrderBySubmittedAtAsc(
						programId != null ? Set.of(programId) : reviewer.programIds(), stored);
		List<PeerWeeklyReport> listed = weeks.stream()
				.filter(week -> statuses.ofWeek(week) == shown)
				// Nobody reviews their own reports, even when they also coordinate the program they mentor in.
				.filter(week -> !week.getMentorId().equals(reviewer.user().getId()))
				.toList();
		Map<UUID, String> names = names(listed.stream().map(PeerWeeklyReport::getMentorId).collect(Collectors.toSet()));
		return listed.stream()
				.map(week -> new PeerReviewQueueItemResponse(PeerReportKind.WEEKLY, week.getId(), week.getProgramId(),
						week.getMentorId(), names.get(week.getMentorId()), week.getWeekStart(), null, null, null,
						statuses.ofWeek(week), week.getSubmittedAt()))
				.sorted(Comparator.comparing(PeerReviewQueueItemResponse::submittedAt,
						Comparator.nullsLast(Comparator.<Instant>naturalOrder()))
						.thenComparing(PeerReviewQueueItemResponse::id))
				.toList();
	}

	/** A meeting report of a week the reviewer may see (sent and not back with its mentor). */
	@Transactional(readOnly = true)
	public PeerReviewedReportResponse meetingReport(UUID actorId, UUID reportId) {
		PeerMeetingReport report = reviewableMeetingReport(requireReviewer(actorId), reportId);
		Meeting meeting = meetingRepository.findById(report.getMeetingId()).orElse(null);
		requireWeekReadable(report.getMentorId(), report.getProgramId(),
				meeting == null ? null : calendar.dateOf(meeting.getScheduledAt()), reportId);
		return meetingResponse(report);
	}

	/** A day report of a week the reviewer may see (sent and not back with its mentor). */
	@Transactional(readOnly = true)
	public PeerReviewedReportResponse dailyReport(UUID actorId, UUID reportId) {
		PeerDailyReport report = reviewable(requireReviewer(actorId),
				dailyReportRepository.findById(reportId).orElse(null), reportId);
		requireWeekReadable(report.getMentorId(), report.getProgramId(), report.getReportDate(), reportId);
		return dailyResponse(report);
	}

	/**
	 * Only the week is reviewed, so its days and meeting reports open with it: while the week is still the mentor's
	 * (not sent, or sent back) they stay closed.
	 */
	private void requireWeekReadable(UUID mentorId, UUID programId, @Nullable LocalDate day, UUID reportId) {
		if (!weekReadable(mentorId, programId, day)) {
			throw new ResourceNotFoundException("Peer report not found: " + reportId);
		}
	}

	private boolean weekReadable(UUID mentorId, UUID programId, @Nullable LocalDate day) {
		return sentWeek(mentorId, day).filter(week -> Objects.equals(week.getProgramId(), programId)).isPresent();
	}

	/** The mentor's sent summary of the week {@code day} falls in, under whichever program it was filed. */
	private Optional<PeerWeeklyReport> sentWeek(UUID mentorId, @Nullable LocalDate day) {
		if (day == null) {
			return Optional.empty();
		}
		return weeklyReportRepository.findByMentorIdAndWeekStart(mentorId, calendar.weekStartOf(day))
				.filter(week -> READABLE.contains(week.getStatus()));
	}

	/** A session's meeting report as the reviewer would find it, and its id when they may open it. */
	public record SessionReport(PeerSessionReportState state, @Nullable UUID reportId) {
	}

	/**
	 * Where the meeting report of {@code mentee}'s session in {@code programId} stands for the reviewer, by the same
	 * rules {@link #meetingReport} opens it with and the page for that program shows it with, so a READABLE answer is
	 * one that page opens.
	 */
	@Transactional(readOnly = true)
	public SessionReport sessionReport(UUID actorId, UUID programId, Meeting meeting, UUID menteeId) {
		Reviewer reviewer = requireReviewer(actorId);
		PeerMeetingReport report = meetingReportRepository.findByMeetingIdAndMenteeId(meeting.getId(), menteeId)
				.filter(found -> READABLE.contains(found.getStatus()))
				.orElse(null);
		if (report == null) {
			return new SessionReport(noReportExpected(meeting)
					? PeerSessionReportState.NOT_EXPECTED
					: PeerSessionReportState.NOT_SENT, null);
		}
		if (reviewer.user().getId().equals(report.getMentorId())) {
			return new SessionReport(PeerSessionReportState.OWN_REPORT, null);
		}
		// Sent, so "not sent" would be false; but neither this program's page nor the review screens open it.
		if (!Objects.equals(report.getProgramId(), programId) || !reviewer.mayReview(report.getProgramId())) {
			return new SessionReport(PeerSessionReportState.OUTSIDE_PROGRAM, null);
		}
		Optional<PeerWeeklyReport> week = sentWeek(report.getMentorId(), calendar.dateOf(meeting.getScheduledAt()));
		if (week.isEmpty()) {
			return new SessionReport(PeerSessionReportState.WITH_WEEKLY_SUMMARY, null);
		}
		// The week is filed under the mentor's running program, the report under the request's: when they differ,
		// the summary is already sent and waiting for it would be forever.
		if (!Objects.equals(week.get().getProgramId(), programId)) {
			return new SessionReport(PeerSessionReportState.OUTSIDE_PROGRAM, null);
		}
		return new SessionReport(PeerSessionReportState.READABLE, report.getId());
	}

	/** Nobody writes a report for a session that was cancelled, missed, or has not started yet. */
	private boolean noReportExpected(Meeting meeting) {
		return meeting.getStatus() == MeetingStatus.CANCELLED || meeting.getNoShowAt() != null
				|| meeting.getScheduledAt().isAfter(calendar.now());
	}

	@Transactional(readOnly = true)
	public PeerReviewedReportResponse weeklyReport(UUID actorId, UUID reportId) {
		PeerWeeklyReport report = reviewable(requireReviewer(actorId),
				weeklyReportRepository.findById(reportId).orElse(null), reportId);
		return weeklyResponse(report);
	}

	/**
	 * Approves a weekly summary waiting for review, and with it the week's sent daily and meeting reports of its
	 * program. Any other state (already decided, past the seven days, back with the mentor) is a conflict.
	 */
	@Transactional
	public PeerReviewedReportResponse approveWeek(UUID actorId, UUID reportId) {
		Reviewer reviewer = requireReviewer(actorId);
		PeerWeeklyReport week = reviewable(reviewer, weeklyReportRepository.findById(reportId).orElse(null), reportId);
		decide(week, reviewer, PeerReportStatus.APPROVED, null);
		approveTheWeeksReports(week, reviewer);
		return weeklyResponse(PeerReportAccess.savedOrConflict(() -> weeklyReportRepository.saveAndFlush(week)));
	}

	/**
	 * Sends a weekly summary back with a note: it reopens for its mentor ("Revizyon Gerekli"); the week's daily and
	 * meeting reports stay as sent.
	 */
	@Transactional
	public PeerReviewedReportResponse requestWeekRevision(UUID actorId, UUID reportId, String note) {
		Reviewer reviewer = requireReviewer(actorId);
		PeerWeeklyReport week = reviewable(reviewer, weeklyReportRepository.findById(reportId).orElse(null), reportId);
		decide(week, reviewer, PeerReportStatus.REVISION_REQUESTED, note.trim());
		return weeklyResponse(PeerReportAccess.savedOrConflict(() -> weeklyReportRepository.saveAndFlush(week)));
	}

	private void decide(PeerWeeklyReport week, Reviewer reviewer, PeerReportStatus outcome, @Nullable String note) {
		if (statuses.ofWeek(week) != PeerReportStatus.IN_REVIEW) {
			throw new ConflictException(Texts.forRequest("error.peerReportNotInReview"));
		}
		record(week, reviewer, outcome, note);
	}

	/** The cascade: the week's sent day reports and meeting reports (of the week's program) are approved with it. */
	private void approveTheWeeksReports(PeerWeeklyReport week, Reviewer reviewer) {
		AppUser mentor = domainLookupService.requireUser(week.getMentorId());
		PeerReportScope scope = PeerReportScope.reviewer(week.getProgramId());
		dailyReportRepository.findByMentorIdAndReportDateBetween(mentor.getId(), week.getWeekStart(),
				week.getWeekStart().plusDays(6)).stream()
				.filter(day -> day.getStatus() == PeerReportStatus.IN_REVIEW)
				.filter(day -> scope.inProgram(day.getProgramId()))
				.forEach(day -> record(day, reviewer, PeerReportStatus.APPROVED, null));
		List<Meeting> meetings = access.inScope(mentor, access.heldMeetings(mentor,
				calendar.startOf(week.getWeekStart()), calendar.startOf(week.getWeekStart().plusDays(7))), scope);
		meetingReports.reportsFor(mentor, meetings, scope).values().stream()
				.filter(report -> report.getStatus() == PeerReportStatus.IN_REVIEW)
				.forEach(report -> record(report, reviewer, PeerReportStatus.APPROVED, null));
	}

	private void record(PeerReportReview report, Reviewer reviewer, PeerReportStatus outcome,
			@Nullable String note) {
		Instant now = calendar.now();
		report.setStatus(outcome);
		report.setReviewedAt(now);
		report.setReviewedBy(reviewer.user().getId());
		report.setUpdatedAt(now);
		// An approval closes the revision round: the earlier "please change" note no longer applies.
		report.setRevisionNote(note);
	}

	private PeerMeetingReport reviewableMeetingReport(Reviewer reviewer, UUID reportId) {
		return reviewable(reviewer, meetingReportRepository.findById(reportId).orElse(null), reportId);
	}

	/**
	 * A sent report of a program the reviewer runs, not their own; a draft, one back with its mentor, a stranger's
	 * report or a missing id is not found.
	 */
	private <R extends PeerReportReview> R reviewable(Reviewer reviewer, @Nullable R report, UUID reportId) {
		if (report == null || !READABLE.contains(report.getStatus()) || !reviewer.mayReview(programOf(report))
				|| reviewer.user().getId().equals(mentorOf(report))) {
			throw new ResourceNotFoundException("Peer report not found: " + reportId);
		}
		return report;
	}

	private static UUID programOf(PeerReportReview report) {
		return switch (report) {
		case PeerMeetingReport meeting -> meeting.getProgramId();
		case PeerDailyReport daily -> daily.getProgramId();
		case PeerWeeklyReport weekly -> weekly.getProgramId();
		default -> throw new IllegalStateException("Unknown report level: " + report.getClass());
		};
	}

	private static UUID mentorOf(PeerReportReview report) {
		return switch (report) {
		case PeerMeetingReport meeting -> meeting.getMentorId();
		case PeerDailyReport daily -> daily.getMentorId();
		case PeerWeeklyReport weekly -> weekly.getMentorId();
		default -> throw new IllegalStateException("Unknown report level: " + report.getClass());
		};
	}

	private PeerReviewedReportResponse meetingResponse(PeerMeetingReport report) {
		AppUser mentor = domainLookupService.requireUser(report.getMentorId());
		Meeting meeting = meetingRepository.findById(report.getMeetingId())
				.orElseThrow(() -> new ResourceNotFoundException("Peer report not found: " + report.getId()));
		return new PeerReviewedReportResponse(PeerReportKind.MEETING, report.getId(), report.getProgramId(),
				mentorOf(mentor), meetingReports.response(mentor, meeting, report, scopeOf(report.getProgramId())),
				null,
				null);
	}

	private PeerReviewedReportResponse dailyResponse(PeerDailyReport report) {
		AppUser mentor = domainLookupService.requireUser(report.getMentorId());
		return new PeerReviewedReportResponse(PeerReportKind.DAILY, report.getId(), report.getProgramId(),
				mentorOf(mentor), null,
				dailyReports.response(mentor, report.getReportDate(), report, scopeOf(report.getProgramId())), null);
	}

	private PeerReviewedReportResponse weeklyResponse(PeerWeeklyReport report) {
		AppUser mentor = domainLookupService.requireUser(report.getMentorId());
		return new PeerReviewedReportResponse(PeerReportKind.WEEKLY, report.getId(), report.getProgramId(),
				mentorOf(mentor), null, null,
				weeklyReports.response(mentor, report.getWeekStart(), report, scopeOf(report.getProgramId())));
	}

	private static PeerReportScope scopeOf(UUID programId) {
		return PeerReportScope.reviewer(programId);
	}

	private static PeerReviewedReportResponse.Mentor mentorOf(AppUser mentor) {
		return new PeerReviewedReportResponse.Mentor(mentor.getId(), mentor.getFullName());
	}

	private Map<UUID, String> names(Collection<UUID> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		return userRepository.findAllById(ids).stream()
				.collect(Collectors.toMap(AppUser::getId, user -> Objects.requireNonNullElse(user.getFullName(), "")));
	}

	/** An admin, or a coordinator who runs at least one peer program; anyone else is refused. */
	private Reviewer requireReviewer(UUID actorId) {
		AppUser actor = domainLookupService.requireUser(actorId);
		if (actor.getStatus() != UserAccountStatus.APPROVED) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.peerReportReviewersOnly"));
		}
		if (actor.has(UserRole.ADMIN)) {
			return new Reviewer(actor, true, Set.of());
		}
		// The program's coordinator rows outlive the role: someone made a mentor or a student since is no reviewer.
		if (!actor.has(UserRole.COORDINATOR)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.peerReportReviewersOnly"));
		}
		Set<UUID> programs = ProgramCoordination.programsOf(actor.getId(), programRepository,
				programCoordinatorRepository).stream()
				.filter(program -> featureAccess.of(actor, program).contains(ProgramFeature.PEER_MENTORING))
				.map(Program::getId)
				.collect(Collectors.toSet());
		if (programs.isEmpty()) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.peerReportReviewersOnly"));
		}
		return new Reviewer(actor, false, programs);
	}

	private record Reviewer(AppUser user, boolean admin, Set<UUID> programIds) {

		/** A report without a program (its mentor had none running) is the admins' alone. */
		boolean mayReview(UUID programId) {
			return admin || (programId != null && programIds.contains(programId));
		}
	}
}
