package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.PeerTopicCategory;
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
 * Either student ends an accepted peer mentoring, or cancels one of its sessions before it starts. Ending the
 * mentoring cancels every session still to start, so the mentor's slots open again; held sessions and their reports
 * stay. The other person hears of it in the app and by e-mail, with the reason when one was given.
 */
@Service
public class PeerCancellationService {

	private static final String APPOINTMENTS = "/student/appointments";

	private final PeerMentoringService peerMentoringService;
	private final MentorshipRequestRepository requests;
	private final MeetingRepository meetings;
	private final MentorSlotHolds holds;
	private final NotificationService notifications;
	private final MailService mail;
	private final ApplicationEventPublisher events;
	private final Clock clock;

	@Autowired
	public PeerCancellationService(PeerMentoringService peerMentoringService, MentorshipRequestRepository requests,
			MeetingRepository meetings, MentorSlotHolds holds, NotificationService notifications, MailService mail,
			ApplicationEventPublisher events) {
		this(peerMentoringService, requests, meetings, holds, notifications, mail, events, Clock.systemUTC());
	}

	PeerCancellationService(PeerMentoringService peerMentoringService, MentorshipRequestRepository requests,
			MeetingRepository meetings, MentorSlotHolds holds, NotificationService notifications, MailService mail,
			ApplicationEventPublisher events, Clock clock) {
		this.peerMentoringService = peerMentoringService;
		this.requests = requests;
		this.meetings = meetings;
		this.holds = holds;
		this.notifications = notifications;
		this.mail = mail;
		this.events = events;
		this.clock = clock;
	}

	/** Ends the caller's accepted peer mentoring, as its mentor or its mentee, and cancels its sessions to come. */
	@Transactional
	public PeerMentoringRequestResponse cancelMentoring(UUID actorId, UUID requestId, @Nullable String reason) {
		AppUser student = peerMentoringService.requireStudent(actorId);
		// The mentor's row first, as booking does: a session booked at the same moment is either cancelled here or
		// refused there, never left on an ended mentoring.
		holds.lock(requests.findMentorIdById(requestId)
				.orElseThrow(() -> new ResourceNotFoundException("Peer mentoring not found: " + requestId)));
		MentorshipRequest request = requests.findForUpdate(requestId)
				.filter(found -> isPeerParty(found, student))
				.orElseThrow(() -> new ResourceNotFoundException("Peer mentoring not found: " + requestId));
		if (request.getStatus() != MentorshipRequestStatus.ACCEPTED) {
			throw new InvalidRequestException(Texts.forRequest("error.peerMentoringNotActive"));
		}
		Instant now = clock.instant();
		request.cancel(student, TextUtils.nullToEmpty(reason), now);
		MentorshipRequest saved = requests.saveAndFlush(request);
		List<Meeting> upcoming = meetings.findAllByMentorshipRequestIdForUpdate(requestId).stream()
				.filter(meeting -> isUpcoming(meeting, now))
				.toList();
		upcoming.forEach(this::cancel);
		meetings.saveAllAndFlush(upcoming);

		AppUser other = otherOf(request, student);
		String body = Texts.get(other, "notification.peerMentoringCancelled.body", student.getFullName());
		if (!upcoming.isEmpty()) {
			body += " " + Texts.get(other, "notification.peerMentoringCancelled.sessions", upcoming.size());
		}
		tell(other, Texts.get(other, "notification.peerMentoringCancelled.title"), body, saved.getCancelReason());
		return peerMentoringService.toResponse(saved);
	}

	/** Cancels one of the caller's peer sessions that has not started yet; the mentoring itself goes on. */
	@Transactional
	public void cancelSession(UUID actorId, UUID meetingId, @Nullable String reason) {
		AppUser student = peerMentoringService.requireStudent(actorId);
		Meeting meeting = meetings.findForUpdate(meetingId)
				.orElseThrow(() -> new ResourceNotFoundException("Meeting not found: " + meetingId));
		MentorshipRequest request = meeting.getMentorshipRequest();
		if (request == null || !isPeerParty(request, student)) {
			throw new ResourceNotFoundException("Meeting not found: " + meetingId);
		}
		if (!isUpcoming(meeting, clock.instant())) {
			throw new InvalidRequestException(Texts.forRequest("error.peerSessionNotCancellable"));
		}
		cancel(meeting);
		meetings.saveAndFlush(meeting);

		AppUser other = otherOf(request, student);
		tell(other, Texts.get(other, "notification.peerSessionCancelled.title"),
				Texts.get(other, "notification.peerSessionCancelled.body", student.getFullName(),
						MeetingSlotTimes.formatForPeople(meeting.getScheduledAt(), other.getPreferredLanguage())),
				TextUtils.normalizeOptional(reason));
	}

	/**
	 * The bot may already wait in the room a few minutes before the start; a session that never took place keeps
	 * nothing it heard.
	 */
	private void cancel(Meeting meeting) {
		PeerBotRecall.discardingIfInRoom(meeting, events);
		meeting.setStatus(MeetingStatus.CANCELLED);
	}

	private void tell(AppUser recipient, String title, String body, @Nullable String reason) {
		String text = reason == null
				? body
				: body + " " + Texts.get(recipient, "notification.peerCancelled.reason", reason);
		notifications.create(recipient, NotificationCategory.MEETING_CHANGE, title, text, APPOINTMENTS);
		mail.sendAfterCommit(recipient.getEmail(), title, Texts.get(recipient, "mail.peerCancelled.body",
				recipient.getFullName(), text, mail.link(APPOINTMENTS)));
	}

	private static boolean isUpcoming(Meeting meeting, Instant now) {
		return meeting.getStatus() == MeetingStatus.SCHEDULED && meeting.getScheduledAt().isAfter(now);
	}

	/** A peer request the student sent or received; anything else is treated as not there. */
	private static boolean isPeerParty(MentorshipRequest request, AppUser student) {
		return PeerTopicCategory.fromText(request.getSupportArea()) != null
				&& (request.getMentor().getId().equals(student.getId())
						|| request.getRequester().getId().equals(student.getId()));
	}

	private static AppUser otherOf(MentorshipRequest request, AppUser student) {
		return request.getMentor().getId().equals(student.getId()) ? request.getRequester() : request.getMentor();
	}
}
