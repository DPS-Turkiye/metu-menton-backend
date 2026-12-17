package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingProposalStatus;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.PeerSessionCancelCategory;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.dto.responses.PeerMentoringRequestResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

/**
 * Either student ends an accepted peer mentoring (or the program's coordinator does, {@link #endAsCoordinator}), or
 * a student cancels one of its sessions before it starts. Ending the
 * mentoring cancels every session still to start, so the mentor's slots open again; held sessions and their reports
 * stay. Each cancelled session keeps who cancelled it, when, why and whether it was late. The other person hears of
 * it in the app and by e-mail: the mentoring's reason when one was given, a session's reason category (its note is
 * only for the program's staff).
 */
@Service
public class PeerCancellationService {

	private static final String APPOINTMENTS = "/student/appointments";
	/** {@code notification.body} is VARCHAR(500); the mail carries the whole reason. */
	private static final int NOTIFICATION_BODY_MAX = 500;

	private final PeerMentoringService peerMentoringService;
	private final MentorshipRequestRepository requests;
	private final MeetingRepository meetings;
	private final MentorSlotHolds holds;
	private final NotificationService notifications;
	private final MailService mail;
	private final ApplicationEventPublisher events;
	private final PeerMeetingProposalService proposals;
	private final Clock clock;

	@Autowired
	public PeerCancellationService(PeerMentoringService peerMentoringService, MentorshipRequestRepository requests,
			MeetingRepository meetings, MentorSlotHolds holds, NotificationService notifications, MailService mail,
			ApplicationEventPublisher events, PeerMeetingProposalService proposals) {
		this(peerMentoringService, requests, meetings, holds, notifications, mail, events, proposals,
				Clock.systemUTC());
	}

	PeerCancellationService(PeerMentoringService peerMentoringService, MentorshipRequestRepository requests,
			MeetingRepository meetings, MentorSlotHolds holds, NotificationService notifications, MailService mail,
			ApplicationEventPublisher events, PeerMeetingProposalService proposals, Clock clock) {
		this.peerMentoringService = peerMentoringService;
		this.requests = requests;
		this.meetings = meetings;
		this.holds = holds;
		this.notifications = notifications;
		this.mail = mail;
		this.events = events;
		this.proposals = proposals;
		this.clock = clock;
	}

	/** Ends the caller's accepted peer mentoring, as its mentor or its mentee, and cancels its sessions to come. */
	@Transactional
	public PeerMentoringRequestResponse cancelMentoring(UUID actorId, UUID requestId, @Nullable String reason) {
		AppUser student = peerMentoringService.requireStudent(actorId);
		// Checked before any lock, so nobody outside the pair can hold the mentor's row.
		MentorshipRequestRepository.Parties parties = requests.findPartiesById(requestId)
				.filter(found -> isPeerParty(found.getSupportArea(), found.getMentorId(), found.getRequesterId(),
						student))
				.orElseThrow(() -> new ResourceNotFoundException("Peer mentoring not found: " + requestId));
		Ended ended = end(requestId, parties, student, reason);
		MentorshipRequest saved = ended.request();
		AppUser other = otherOf(saved, student);
		String body = Texts.get(other, "notification.peerMentoringCancelled.body", student.getFullName())
				+ sessionsLine(other, ended.cancelledSessions());
		tell(other, Texts.get(other, "notification.peerMentoringCancelled.title"), body, saved.getCancelReason());
		return peerMentoringService.toResponse(saved);
	}

	/**
	 * A coordinator ends a peer match of a program they run (the caller has checked that), as either student could:
	 * its sessions still to come are cancelled, and both students hear of it.
	 */
	@Transactional
	public void endAsCoordinator(AppUser coordinator, UUID requestId, @Nullable String reason) {
		MentorshipRequestRepository.Parties parties = requests.findPartiesById(requestId)
				.filter(found -> PeerTopicCategory.fromText(found.getSupportArea()) != null)
				.orElseThrow(() -> new ResourceNotFoundException("Peer mentoring not found: " + requestId));
		Ended ended = end(requestId, parties, coordinator, reason);
		MentorshipRequest saved = ended.request();
		for (AppUser student : List.of(saved.getMentor(), saved.getRequester())) {
			String body = Texts.get(student, "notification.peerMatchEndedByCoordinator.body",
					otherOf(saved, student).getFullName()) + sessionsLine(student, ended.cancelledSessions());
			tell(student, Texts.get(student, "notification.peerMatchEndedByCoordinator.title"), body,
					saved.getCancelReason());
		}
	}

	private record Ended(MentorshipRequest request, int cancelledSessions) {
	}

	/**
	 * Ends an accepted peer match for {@code by}: the request is cancelled with the reason, every session still to
	 * start goes with it, and a time still waiting for answers is withdrawn.
	 */
	private Ended end(UUID requestId, MentorshipRequestRepository.Parties parties, AppUser by,
			@Nullable String reason) {
		requireAccepted(parties.getStatus());
		// The mentor's row first, as booking a first session does, so that booking sees this cancel once it commits.
		holds.lock(parties.getMentorId());
		MentorshipRequest request = requests.findForUpdate(requestId)
				.orElseThrow(() -> new ResourceNotFoundException("Peer mentoring not found: " + requestId));
		requireAccepted(request.getStatus());
		Instant now = clock.instant();
		request.cancel(by, TextUtils.nullToEmpty(oneLine(reason)), now);
		MentorshipRequest saved = requests.saveAndFlush(request);
		List<Meeting> upcoming = meetings.findAllByMentorshipRequestIdForUpdate(requestId).stream()
				.filter(meeting -> isUpcoming(meeting, now))
				.toList();
		// The mentoring's own reason stays on the request; its sessions only say why they went.
		upcoming.forEach(meeting -> cancel(meeting, by, now, PeerSessionCancelCategory.MENTORING_ENDED, null));
		meetings.saveAllAndFlush(upcoming);
		proposals.closePending(requestId, MeetingProposalStatus.WITHDRAWN);
		return new Ended(saved, upcoming.size());
	}

	private static String sessionsLine(AppUser reader, int cancelledSessions) {
		return cancelledSessions == 0 ? ""
				: " " + Texts.get(reader, "notification.peerMentoringCancelled.sessions", cancelledSessions);
	}

	/**
	 * Cancels one of the caller's peer sessions that has not started yet, for a reason the caller picks; the
	 * mentoring itself goes on. A second click, or the other student cancelling at the same moment, waits for the
	 * meeting's row and is then refused, so a session is cancelled once and its record kept as the first one wrote it.
	 */
	@Transactional
	public void cancelSession(UUID actorId, UUID meetingId, PeerSessionCancelCategory category,
			@Nullable String note) {
		if (!category.selectable()) {
			throw new InvalidRequestException(Texts.forRequest("error.peerCancelCategoryInvalid"));
		}
		AppUser student = peerMentoringService.requireStudent(actorId);
		// Checked before the lock, so nobody outside the pair can hold the meeting's row.
		if (meetings.findPartiesByMeetingId(meetingId)
				.filter(found -> isPeerParty(found.getSupportArea(), found.getMentorId(), found.getRequesterId(),
						student))
				.isEmpty()) {
			throw new ResourceNotFoundException("Meeting not found: " + meetingId);
		}
		Meeting meeting = meetings.findForUpdate(meetingId)
				.orElseThrow(() -> new ResourceNotFoundException("Meeting not found: " + meetingId));
		MentorshipRequest request = Objects.requireNonNull(meeting.getMentorshipRequest());
		Instant now = clock.instant();
		if (!isUpcoming(meeting, now)) {
			throw new InvalidRequestException(Texts.forRequest("error.peerSessionNotCancellable"));
		}
		cancel(meeting, student, now, category, oneLine(note));
		meetings.saveAndFlush(meeting);

		AppUser other = otherOf(request, student);
		tell(other, Texts.get(other, "notification.peerSessionCancelled.title"),
				Texts.get(other, "notification.peerSessionCancelled.body", student.getFullName(),
						MeetingSlotTimes.formatForPeople(meeting.getScheduledAt(), other.getPreferredLanguage())),
				Texts.get(other, "peerCancelCategory." + category.name()));
	}

	/**
	 * The bot may already wait in the room a few minutes before the start; a session that never took place keeps
	 * nothing it heard.
	 */
	private void cancel(Meeting meeting, AppUser by, Instant at, PeerSessionCancelCategory category,
			@Nullable String note) {
		PeerBotRecall.discardingIfInRoom(meeting, events);
		meeting.cancel(by, at, category, note);
	}

	private void tell(AppUser recipient, String title, String body, @Nullable String reason) {
		// An erased account keeps its requests; it gets no notice and no mail at its placeholder address.
		if (recipient.getStatus() != UserAccountStatus.APPROVED) {
			return;
		}
		String text = reason == null
				? body
				: body + " " + Texts.get(recipient, "notification.peerCancelled.reason", reason);
		notifications.create(recipient, NotificationCategory.MEETING_CHANGE, title,
				TextUtils.clip(text, NOTIFICATION_BODY_MAX), APPOINTMENTS);
		mail.sendOptionalAfterCommit(recipient, NotificationCategory.MEETING_CHANGE, title,
				Texts.get(recipient, "mail.peerCancelled.body",
						recipient.getFullName(), text, mail.link(APPOINTMENTS)));
	}

	private static boolean isUpcoming(Meeting meeting, Instant now) {
		return meeting.getStatus() == MeetingStatus.SCHEDULED && meeting.getScheduledAt().isAfter(now);
	}

	private static void requireAccepted(MentorshipRequestStatus status) {
		if (status != MentorshipRequestStatus.ACCEPTED) {
			throw new InvalidRequestException(Texts.forRequest("error.peerMentoringNotActive"));
		}
	}

	/** The reason goes into a notification, a mail and a report row, so it may not lay out lines of its own there. */
	private static @Nullable String oneLine(@Nullable String reason) {
		String trimmed = TextUtils.normalizeOptional(reason);
		return trimmed == null ? null : trimmed.replaceAll("\\s+", " ");
	}

	/** A peer request the student sent or received; anything else is treated as not there. */
	private static boolean isPeerParty(String supportArea, UUID mentorId, UUID requesterId, AppUser student) {
		return PeerTopicCategory.fromText(supportArea) != null
				&& (mentorId.equals(student.getId()) || requesterId.equals(student.getId()));
	}

	private static AppUser otherOf(MentorshipRequest request, AppUser student) {
		return request.getMentor().getId().equals(student.getId()) ? request.getRequester() : request.getMentor();
	}
}
