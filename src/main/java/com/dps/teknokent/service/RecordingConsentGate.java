package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * Where the edition records only by consent, the one check between a meeting and the transcript bot. The bot is sent
 * to, and a transcript or report kept for, a session both people agreed to record in a Meet room of its own, never
 * one that only has its recording flag set (a guest copy, a meeting made through another endpoint) or that shares
 * its room with another meeting near its time, whose people would land in the transcript.
 */
@Component
@RequiredArgsConstructor
public class RecordingConsentGate {

	/** Another meeting on the same Meet code this close before or after a session shares its room. */
	static final Duration ROOM_BUFFER = Duration.ofHours(1);
	/** Longest meeting looked back for when checking what overlaps a session. */
	private static final Duration LOOKBACK = Duration.ofHours(24);
	/** What the bot can hear: from its join, just before the start, to the watchdog's close after the end. */
	private static final Duration HEARD_BEFORE = Duration.ofMinutes(TranscriptBotConstants.BOT_JOIN_LEAD_MINUTES);
	private static final Duration HEARD_AFTER = Duration.ofMinutes(TranscriptBotConstants.SLOT_GRACE_MINUTES + 1);

	private final EditionService editionService;
	private final MeetingRepository meetingRepository;
	private final PeerRecordingSettings settings;

	/** The span a stored transcript is cut to; null keeps everything the bot heard. */
	public record Window(Instant from, Instant until) {
	}

	/** The meetings that may keep what the bot heard, and the span it is cut to. */
	public record Keep(List<UUID> meetingIds, @Nullable Window window) {
	}

	/**
	 * Whether the bot may be sent: recording is switched on, both agreed, the session (perhaps moved since they did)
	 * is inside the bot's hours, and its room is its own. Switched off, no bot goes anywhere.
	 */
	public boolean mayDispatch(Meeting meeting) {
		if (!recordsOnlyByConsent()) {
			return true;
		}
		return settings.available()
				&& bothAgreed(meeting)
				&& meeting.getRecordingStoppedAt() == null
				&& meeting.getRecordingDeletedAt() == null
				&& settings.withinHours(meeting.getScheduledAt(), durationMinutes(meeting))
				&& !sharesRoom(meeting);
	}

	/** Of {@code meetingIds}, the ones that keep a transcript and report, in their given order. */
	public Keep keep(List<UUID> meetingIds) {
		if (!recordsOnlyByConsent() || meetingIds.isEmpty()) {
			return new Keep(meetingIds, null);
		}
		List<Meeting> kept = meetingRepository.findAllById(meetingIds).stream()
				.filter(meeting -> bothAgreed(meeting) && meeting.getRecordingDeletedAt() == null
						&& !sharesRoom(meeting))
				.sorted(Comparator.comparingInt(meeting -> meetingIds.indexOf(meeting.getId())))
				.toList();
		if (kept.isEmpty()) {
			return new Keep(List.of(), null);
		}
		Instant from = kept.stream().map(Meeting::getScheduledAt).min(Comparator.naturalOrder()).orElseThrow();
		// A bot someone stopped may have stayed on when the provider didn't answer; nothing after the stop is kept.
		Instant until = kept.stream().map(RecordingConsentGate::heardUntil).max(Comparator.naturalOrder())
				.orElseThrow();
		return new Keep(kept.stream().map(Meeting::getId).toList(), new Window(from.minus(HEARD_BEFORE), until));
	}

	/**
	 * Whether another meeting that isn't cancelled uses the session's Meet code within an hour of it. A session
	 * without a Meet link shares nothing yet.
	 */
	public boolean sharesRoom(Meeting meeting) {
		Optional<String> code = meetCode(meeting);
		if (code.isEmpty()) {
			return false;
		}
		Instant from = meeting.getScheduledAt().minus(ROOM_BUFFER);
		Instant until = endsAt(meeting).plus(ROOM_BUFFER);
		return meetingRepository
				.findByMeetLinkContainingIgnoreCaseAndStatusNotAndScheduledAtBetween(
						code.get(), MeetingStatus.CANCELLED, from.minus(LOOKBACK), until)
				.stream()
				.filter(other -> !other.getId().equals(meeting.getId()))
				.filter(other -> code.equals(meetCode(other)))
				.anyMatch(other -> other.getScheduledAt().isBefore(until) && endsAt(other).isAfter(from));
	}

	/** The bot was sent into the session's room and is still there: not stopped, not deleted, the session not over. */
	public static boolean botInRoom(Meeting meeting) {
		return meeting.getBotDispatchedAt() != null && meeting.getStatus() == MeetingStatus.SCHEDULED
				&& meeting.getRecordingStoppedAt() == null && meeting.getRecordingDeletedAt() == null;
	}

	/**
	 * Refuses a new link or time for a peer session whose bot is in the room: it would stay behind in the old room with
	 * nothing watching it. Both may change them again once it is stopped or the session is over.
	 */
	public static void refuseMoveWhileRecording(Meeting meeting) {
		if (bothAgreed(meeting) && botInRoom(meeting)) {
			throw new ConflictException(Texts.forRequest("error.peerRecordingBotInRoom"));
		}
	}

	public static boolean bothAgreed(Meeting meeting) {
		return meeting.getRecordConsentMentorAt() != null && meeting.getRecordConsentMenteeAt() != null;
	}

	private boolean recordsOnlyByConsent() {
		return editionService.current().recordsOnlyByConsent();
	}

	private static Optional<String> meetCode(Meeting meeting) {
		String link = meeting.getMeetLink();
		return link == null || link.isBlank()
				? Optional.empty()
				: MeetingUrlParser.tryParse(link.trim())
						.map(parsed -> parsed.nativeMeetingId().toLowerCase(Locale.ROOT));
	}

	private static Instant heardUntil(Meeting meeting) {
		Instant end = endsAt(meeting).plus(HEARD_AFTER);
		Instant stopped = meeting.getRecordingStoppedAt();
		return stopped != null && stopped.isBefore(end) ? stopped : end;
	}

	private static Instant endsAt(Meeting meeting) {
		return meeting.getScheduledAt().plus(Duration.ofMinutes(durationMinutes(meeting)));
	}

	static int durationMinutes(Meeting meeting) {
		Integer minutes = meeting.getDurationMinutes();
		return minutes == null ? TranscriptBotConstants.DEFAULT_DURATION_MINUTES : minutes;
	}
}
