package com.dps.teknokent.service;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;

import com.dps.teknokent.entity.Meeting;

/**
 * Sends the recording bot out of a peer session that is completed, cancelled, deleted or erased while it is in the
 * room, so it never stays there with nothing watching it. The watchdog stops the bot once the closing transaction has
 * committed. A completed or cancelled session keeps what it heard, cut at the stop, as with "Kaydı durdur"; a deleted
 * session or an erased person's keeps nothing.
 */
public final class PeerBotRecall {

	/** A peer session's bot was sent out; published inside the closing transaction. */
	public record Recalled(UUID meetingId, @Nullable String meetLink, boolean keep) {
	}

	private PeerBotRecall() {
	}

	/** Call before the meeting's status changes: only a planned session has its bot in the room. */
	public static void ifInRoom(Meeting meeting, ApplicationEventPublisher publisher) {
		recall(meeting, publisher, true);
	}

	/** As {@link #ifInRoom}, but nothing the bot heard is stored. */
	public static void discardingIfInRoom(Meeting meeting, ApplicationEventPublisher publisher) {
		recall(meeting, publisher, false);
	}

	private static void recall(Meeting meeting, ApplicationEventPublisher publisher, boolean keep) {
		if (!RecordingConsentGate.bothAgreed(meeting) || !RecordingConsentGate.botInRoom(meeting)) {
			return;
		}
		Instant now = Instant.now();
		meeting.setRecordingStoppedAt(now);
		if (!keep) {
			meeting.setRecordingDeletedAt(now);
		}
		publisher.publishEvent(new Recalled(meeting.getId(), meeting.getMeetLink(), keep));
	}
}
