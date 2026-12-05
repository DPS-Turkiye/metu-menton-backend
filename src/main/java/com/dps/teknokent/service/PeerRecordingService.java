package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.PeerTopicCategory;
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

/**
 * Recording a peer session with the transcript bot. Both people must agree: either may ask first, the bot is sent
 * only once both have, and either may take it back until the bot joins. The transcript and the AI meeting report it
 * leads to are read by those two only.
 */
@Service
public class PeerRecordingService {

	private final PeerMentoringService peerMentoringService;
	private final DomainLookupService domainLookupService;
	private final MeetingRepository meetingRepository;
	private final TranscriptBotCapacityService capacity;
	private final MeetingAssistantShareService shareService;
	private final PeerRecordingSettings settings;
	private final Clock clock;

	@Autowired
	public PeerRecordingService(PeerMentoringService peerMentoringService, DomainLookupService domainLookupService,
			MeetingRepository meetingRepository, TranscriptBotCapacityService capacity,
			MeetingAssistantShareService shareService, PeerRecordingSettings settings) {
		this(peerMentoringService, domainLookupService, meetingRepository, capacity, shareService, settings,
				Clock.systemUTC());
	}

	PeerRecordingService(PeerMentoringService peerMentoringService, DomainLookupService domainLookupService,
			MeetingRepository meetingRepository, TranscriptBotCapacityService capacity,
			MeetingAssistantShareService shareService, PeerRecordingSettings settings, Clock clock) {
		this.peerMentoringService = peerMentoringService;
		this.domainLookupService = domainLookupService;
		this.meetingRepository = meetingRepository;
		this.capacity = capacity;
		this.shareService = shareService;
		this.settings = settings;
		this.clock = clock;
	}

	/** Gives or takes back the caller's consent to record the session, and turns the bot on or off with it. */
	@Transactional
	public AppointmentResponse.Recording setConsent(UUID actorId, UUID meetingId, boolean consent) {
		Session session = requireSession(actorId, meetingId);
		Meeting meeting = session.meeting();
		if (!settings.available()) {
			throw new ConflictException(Texts.forRequest("error.peerRecordingOff"));
		}
		if (!changeable(meeting, session.request())) {
			throw new ConflictException(Texts.forRequest("error.peerRecordingClosed"));
		}
		@Nullable
		Instant agreedAt = consent ? clock.instant() : null;
		if (session.asMentor()) {
			meeting.setRecordConsentMentorAt(agreedAt);
		} else {
			meeting.setRecordConsentMenteeAt(agreedAt);
		}
		boolean bothAgreed = meeting.getRecordConsentMentorAt() != null && meeting.getRecordConsentMenteeAt() != null;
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

	/** The stored transcript and AI meeting report, for the session's two people only. */
	@Transactional(readOnly = true)
	public MeetingAssistantShareResponse recording(UUID actorId, UUID meetingId) {
		requireSession(actorId, meetingId);
		return shareService.find(meetingId, null, actorId);
	}

	/**
	 * The recording as {@code viewer}'s side sees it; null when the session can't be recorded and nothing recorded
	 * is stored, so a deployment with recording off shows nothing.
	 */
	public AppointmentResponse.@Nullable Recording state(Meeting meeting, MentorshipRequest request, boolean asMentor,
			@Nullable MeetingAssistantShare share) {
		boolean transcriptReady = share != null && stored(share.getTranscriptS3Key(), share.getTranscript());
		boolean reportReady = share != null && stored(share.getReportS3Key(), share.getReport());
		boolean recordable = settings.available() && online(meeting, request)
				&& meeting.getStatus() == MeetingStatus.SCHEDULED;
		if (!recordable && !transcriptReady && !reportReady) {
			return null;
		}
		return recording(meeting, request, asMentor, transcriptReady, reportReady);
	}

	private AppointmentResponse.Recording recording(Meeting meeting, MentorshipRequest request, boolean asMentor,
			boolean transcriptReady, boolean reportReady) {
		Instant mentor = meeting.getRecordConsentMentorAt();
		Instant mentee = meeting.getRecordConsentMenteeAt();
		return new AppointmentResponse.Recording(
				settings.available() && changeable(meeting, request),
				(asMentor ? mentor : mentee) != null,
				(asMentor ? mentee : mentor) != null,
				transcriptReady,
				reportReady);
	}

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
