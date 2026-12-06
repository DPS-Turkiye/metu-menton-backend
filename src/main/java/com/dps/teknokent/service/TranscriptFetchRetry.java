package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

import lombok.RequiredArgsConstructor;

/**
 * Asking the provider again for a transcript it could not hand over when the bot left (it was down, or answered with
 * an error): the wait doubles from a minute up to {@link #LONGEST_WAIT}, and about {@link #GIVE_UP_AFTER} after the
 * session the tries stop and the session says so. The rows are locked first, as everywhere a meeting is written, so a
 * consent, stop or deletion saved meanwhile is not written back.
 */
@Service
@RequiredArgsConstructor
public class TranscriptFetchRetry {

	static final Duration FIRST_WAIT = Duration.ofMinutes(1);
	static final Duration LONGEST_WAIT = Duration.ofHours(12);
	static final Duration GIVE_UP_AFTER = Duration.ofDays(5);
	/**
	 * How long a try that was taken may run before it counts as lost (the app restarted, or the try broke before it
	 * could say how it went) and is taken again.
	 */
	static final Duration LEASE = Duration.ofMinutes(10);

	/** A transcript due to be asked for again: the meeting and the Meet link its bot was in. */
	public record Due(UUID meetingId, @Nullable String meetLink) {
	}

	private final MeetingRepository meetingRepository;

	/** Asking failed: the next try is set, or, once the session is long enough over, the tries are given up. */
	@Transactional
	public void failed(Collection<UUID> meetingIds, Instant now) {
		for (Meeting meeting : meetingRepository.findAllForUpdate(meetingIds)) {
			int attempts = meeting.getTranscriptAttempts() + 1;
			meeting.setTranscriptAttempts(attempts);
			Instant next = now.plus(wait(attempts));
			if (next.isAfter(endsAt(meeting).plus(GIVE_UP_AFTER))) {
				meeting.setTranscriptRetryAt(null);
				meeting.setTranscriptFailedAt(now);
			} else {
				meeting.setTranscriptRetryAt(next);
			}
		}
	}

	/** The transcript came (or there was none to ask for): nothing waits any more. */
	@Transactional
	public void done(Collection<UUID> meetingIds) {
		for (Meeting meeting : meetingRepository.findAllForUpdate(meetingIds)) {
			if (meeting.getTranscriptRetryAt() != null || meeting.getTranscriptAttempts() > 0) {
				meeting.setTranscriptRetryAt(null);
				meeting.setTranscriptAttempts(0);
			}
		}
	}

	/**
	 * The tries due now. Each is moved {@link #LEASE} ahead rather than taken off the queue, so the next tick does not
	 * start it again while it runs, a try that is lost comes back by itself, and the session keeps saying the
	 * transcript is on its way. {@link #failed} or {@link #done} then replaces the lease.
	 */
	@Transactional
	public List<Due> takeDue(Instant now) {
		return meetingRepository.findTranscriptRetriesDue(now).stream()
				.map(meeting -> {
					meeting.setTranscriptRetryAt(now.plus(LEASE));
					return new Due(meeting.getId(), meeting.getMeetLink());
				})
				.toList();
	}

	/** There is nothing left to ask with (the session's link was removed): the tries stop as failed. */
	@Transactional
	public void giveUp(Collection<UUID> meetingIds, Instant now) {
		for (Meeting meeting : meetingRepository.findAllForUpdate(meetingIds)) {
			meeting.setTranscriptRetryAt(null);
			meeting.setTranscriptFailedAt(now);
		}
	}

	/** 1, 2, 4 … minutes, at most {@link #LONGEST_WAIT}. */
	static Duration wait(int attempts) {
		int doublings = Math.min(Math.max(attempts - 1, 0), 20);
		Duration wait = FIRST_WAIT.multipliedBy(1L << doublings);
		return wait.compareTo(LONGEST_WAIT) > 0 ? LONGEST_WAIT : wait;
	}

	private static Instant endsAt(Meeting meeting) {
		Integer minutes = meeting.getDurationMinutes();
		int duration = minutes == null ? TranscriptBotConstants.DEFAULT_DURATION_MINUTES : minutes;
		return meeting.getScheduledAt().plus(Duration.ofMinutes(duration));
	}
}
