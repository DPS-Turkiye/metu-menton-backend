package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.dto.responses.AppointmentResponse;
import com.dps.teknokent.dto.responses.MeetingAssistantShareResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingAssistantShare;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.util.Texts;

import lombok.extern.slf4j.Slf4j;

/**
 * Recording a peer session with the transcript bot. Both people must agree: either may ask first, the bot is sent
 * only once both have, and either may take it back until the bot joins. The transcript and the AI meeting report it
 * leads to are read by those two only.
 */
@Slf4j
@Service
public class PeerRecordingService {

	private final PeerMentoringService peerMentoringService;
	private final DomainLookupService domainLookupService;
	private final MeetingRepository meetingRepository;
	private final TranscriptBotCapacityService capacity;
	private final MeetingAssistantShareService shareService;
	private final PeerRecordingSettings settings;
	private final RecordingConsentGate consentGate;
	private final AssistantService assistantService;
	private final Clock clock;

	@Autowired
	public PeerRecordingService(PeerMentoringService peerMentoringService, DomainLookupService domainLookupService,
			MeetingRepository meetingRepository, TranscriptBotCapacityService capacity,
			MeetingAssistantShareService shareService, PeerRecordingSettings settings,
			RecordingConsentGate consentGate, AssistantService assistantService) {
		this(peerMentoringService, domainLookupService, meetingRepository, capacity, shareService, settings,
				consentGate, assistantService, Clock.systemUTC());
	}

	PeerRecordingService(PeerMentoringService peerMentoringService, DomainLookupService domainLookupService,
			MeetingRepository meetingRepository, TranscriptBotCapacityService capacity,
			MeetingAssistantShareService shareService, PeerRecordingSettings settings,
			RecordingConsentGate consentGate, AssistantService assistantService, Clock clock) {
		this.peerMentoringService = peerMentoringService;
		this.domainLookupService = domainLookupService;
		this.meetingRepository = meetingRepository;
		this.capacity = capacity;
		this.shareService = shareService;
		this.settings = settings;
		this.consentGate = consentGate;
		this.assistantService = assistantService;
		this.clock = clock;
	}

	/** Gives or takes back the caller's consent to record the session, and turns the bot on or off with it. */
	@Transactional
	public AppointmentResponse.Recording setConsent(UUID actorId, UUID meetingId, boolean consent) {
		// Locked before it is read: the two people agreeing at once must each see the other's consent.
		meetingRepository.findForUpdate(meetingId);
		Session session = requireSession(actorId, meetingId);
		Meeting meeting = session.meeting();
		// Taking consent back while the bot is in the room stops it.
		if (!consent && recording(meeting)) {
			return stop(session);
		}
		if (!changeable(meeting, session.request())) {
			throw new ConflictException(Texts.forRequest("error.peerRecordingClosed"));
		}
		// Taking consent back always works, also while recording is switched off; giving it needs all of these.
		if (consent && !settings.available()) {
			throw new ConflictException(Texts.forRequest("error.peerRecordingOff"));
		}
		if (consent && !withinHours(meeting)) {
			throw new ConflictException(Texts.forRequest("error.peerRecordingOutsideHours"));
		}
		if (consent && consentGate.sharesRoom(meeting)) {
			throw new ConflictException(Texts.forRequest("error.peerRecordingSharedRoom"));
		}
		@Nullable
		Instant agreedAt = consent ? clock.instant() : null;
		if (session.asMentor()) {
			meeting.setRecordConsentMentorAt(agreedAt);
		} else {
			meeting.setRecordConsentMenteeAt(agreedAt);
		}
		boolean bothAgreed = RecordingConsentGate.bothAgreed(meeting);
		if (bothAgreed && !meeting.isTranscribeRequested()) {
			meeting.setTranscribeRequested(true);
			capacity.requireSlot(meeting);
		} else if (!bothAgreed) {
			meeting.setTranscribeRequested(false);
		}
		meetingRepository.save(meeting);
		// Nothing is recorded before the start, so nothing is ready yet.
		return recording(meeting, session.request(), session.asMentor(), false, false);
	}

	/** Either person sends the bot out of the room at once; what it heard until then is kept unless they delete it. */
	@Transactional
	public AppointmentResponse.Recording stop(UUID actorId, UUID meetingId) {
		meetingRepository.findForUpdate(meetingId);
		Session session = requireSession(actorId, meetingId);
		if (!recording(session.meeting())) {
			throw new ConflictException(Texts.forRequest("error.peerRecordingNotRunning"));
		}
		return stop(session);
	}

	/**
	 * Either person deletes the recording: the bot leaves if it is still in the room, and the stored transcript and
	 * report go. The other person sees that it was deleted, not what it held.
	 */
	@Transactional
	public AppointmentResponse.Recording delete(UUID actorId, UUID meetingId) {
		meetingRepository.findForUpdate(meetingId);
		Session session = requireSession(actorId, meetingId);
		Meeting meeting = session.meeting();
		if (meeting.getRecordingDeletedAt() != null || meeting.getBotDispatchedAt() == null
				|| !RecordingConsentGate.bothAgreed(meeting)) {
			throw new ConflictException(Texts.forRequest("error.peerRecordingNothingToDelete"));
		}
		boolean inRoom = recording(meeting);
		Instant now = clock.instant();
		if (inRoom) {
			meeting.setRecordingStoppedAt(now);
		}
		meeting.setRecordingDeletedAt(now);
		meetingRepository.save(meeting);
		afterCommit(() -> {
			if (inRoom) {
				leaveRoom(meeting);
			}
			try {
				shareService.deleteStored(meeting.getId());
			} catch (RuntimeException failure) {
				// Hidden from both already; the retention job deletes what is left.
				log.warn("A deleted peer recording's stored files could not be removed now: {}", failure.getMessage());
			}
		});
		return recording(meeting, session.request(), session.asMentor(), false, false);
	}

	/** The stored transcript and AI meeting report, for the session's two people only; nothing once deleted. */
	@Transactional(readOnly = true)
	public MeetingAssistantShareResponse recording(UUID actorId, UUID meetingId) {
		Session session = requireSession(actorId, meetingId);
		if (session.meeting().getRecordingDeletedAt() != null) {
			return MeetingAssistantShareResponse.empty(meetingId);
		}
		return shareService.find(meetingId, null, actorId);
	}

	private AppointmentResponse.Recording stop(Session session) {
		Meeting meeting = session.meeting();
		meeting.setRecordingStoppedAt(clock.instant());
		meetingRepository.save(meeting);
		afterCommit(() -> leaveRoom(meeting));
		return recording(meeting, session.request(), session.asMentor(), false, false);
	}

	/** The bot is in the room: sent, the session not closed yet, and nobody stopped it or deleted the recording. */
	private static boolean recording(Meeting meeting) {
		return meeting.getBotDispatchedAt() != null
				&& meeting.getStatus() == MeetingStatus.SCHEDULED
				&& meeting.getRecordingStoppedAt() == null
				&& meeting.getRecordingDeletedAt() == null;
	}

	// The provider is called once the stop is saved, outside the transaction: a slow answer holds no connection, and
	// a failed call leaves the stop in place (the stored transcript is cut at it).
	private void leaveRoom(Meeting meeting) {
		String link = meeting.getMeetLink();
		if (link == null || link.isBlank()) {
			return;
		}
		MeetingUrlParser.tryParse(link.trim()).ifPresent(parsed -> {
			try {
				assistantService.stopBot(parsed.platform(), parsed.nativeMeetingId());
			} catch (RuntimeException failure) {
				log.warn("The recording bot could not be stopped for a peer session: {}", failure.getMessage());
			}
		});
	}

	private static void afterCommit(Runnable action) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			action.run();
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				action.run();
			}
		});
	}

	/**
	 * The recording as {@code viewer}'s side sees it; null when the session can't be recorded and nothing recorded
	 * is stored, so a deployment with recording off shows nothing.
	 */
	public AppointmentResponse.@Nullable Recording state(Meeting meeting, MentorshipRequest request, boolean asMentor,
			@Nullable MeetingAssistantShare share) {
		boolean deleted = meeting.getRecordingDeletedAt() != null;
		boolean transcriptReady = !deleted && share != null
				&& stored(share.getTranscriptS3Key(), share.getTranscript());
		boolean reportReady = !deleted && share != null && stored(share.getReportS3Key(), share.getReport());
		boolean recordable = settings.available() && online(meeting, request)
				&& meeting.getStatus() == MeetingStatus.SCHEDULED;
		// Once someone agreed it stays shown: they can take it back while recording is off, and a session the bot
		// missed can say so after it ends.
		boolean anyConsent = meeting.getRecordConsentMentorAt() != null || meeting.getRecordConsentMenteeAt() != null;
		if (!recordable && !transcriptReady && !reportReady && !anyConsent) {
			return null;
		}
		return recording(meeting, request, asMentor, transcriptReady, reportReady);
	}

	private AppointmentResponse.Recording recording(Meeting meeting, MentorshipRequest request, boolean asMentor,
			boolean transcriptReady, boolean reportReady) {
		Instant mentor = meeting.getRecordConsentMentorAt();
		Instant mentee = meeting.getRecordConsentMenteeAt();
		boolean mine = (asMentor ? mentor : mentee) != null;
		boolean changeable = changeable(meeting, request);
		Instant now = clock.instant();
		// The retention job has deleted whatever was stored; before that, a missing transcript means the bot missed it.
		boolean expired = now.isAfter(meeting.getScheduledAt().plus(settings.retention()));
		boolean stopped = meeting.getRecordingStoppedAt() != null;
		boolean deleted = meeting.getRecordingDeletedAt() != null;
		boolean missed = RecordingConsentGate.bothAgreed(meeting) && !transcriptReady && !expired && !stopped
				&& !deleted && meeting.getStatus() != MeetingStatus.CANCELLED
				&& now.isAfter(endsAt(meeting).plus(MISSED_AFTER));
		return new AppointmentResponse.Recording(
				changeable && (settings.available() || mine),
				withinHours(meeting),
				changeable && consentGate.sharesRoom(meeting),
				mine,
				(asMentor ? mentee : mentor) != null,
				transcriptReady,
				reportReady,
				missed,
				expired,
				recording(meeting),
				stopped,
				!deleted && !expired && meeting.getBotDispatchedAt() != null
						&& RecordingConsentGate.bothAgreed(meeting),
				deleted);
	}

	private boolean withinHours(Meeting meeting) {
		return settings.withinHours(meeting.getScheduledAt(), durationMinutes(meeting));
	}

	private static Instant endsAt(Meeting meeting) {
		return meeting.getScheduledAt().plus(Duration.ofMinutes(durationMinutes(meeting)));
	}

	private static int durationMinutes(Meeting meeting) {
		Integer minutes = meeting.getDurationMinutes();
		return minutes == null ? TranscriptBotConstants.DEFAULT_DURATION_MINUTES : minutes;
	}

	/** How long after a recorded session's end a missing transcript counts as the bot having missed it. */
	static final Duration MISSED_AFTER = Duration.ofMinutes(30);

	private record Session(Meeting meeting, MentorshipRequest request, boolean asMentor) {
	}

	/** The caller's peer session; anyone else's, or a meeting that isn't one, is not found. */
	private Session requireSession(UUID actorId, UUID meetingId) {
		AppUser student = peerMentoringService.requireStudent(actorId);
		Meeting meeting = domainLookupService.requireMeeting(meetingId);
		MentorshipRequest request = meeting.getMentorshipRequest();
		if (request == null || PeerTopicCategory.fromText(request.getSupportArea()) == null) {
			throw new ResourceNotFoundException("Meeting not found: " + meetingId);
		}
		boolean asMentor = request.getMentor().getId().equals(student.getId());
		if (!asMentor && !request.getRequester().getId().equals(student.getId())) {
			throw new ResourceNotFoundException("Meeting not found: " + meetingId);
		}
		return new Session(meeting, request, asMentor);
	}

	/** Consent may change for an upcoming online session until the bot is in the room. */
	private boolean changeable(Meeting meeting, MentorshipRequest request) {
		return online(meeting, request)
				&& meeting.getStatus() == MeetingStatus.SCHEDULED
				&& meeting.getScheduledAt().isAfter(clock.instant())
				&& meeting.getBotDispatchedAt() == null;
	}

	private static boolean online(Meeting meeting, MentorshipRequest request) {
		return meeting.getPlace() == null && request.getMeetingMode() != MeetingMode.IN_PERSON;
	}

	private static boolean stored(@Nullable String s3Key, @Nullable String json) {
		return (s3Key != null && !s3Key.isBlank()) || (json != null && !json.isBlank());
	}
}
