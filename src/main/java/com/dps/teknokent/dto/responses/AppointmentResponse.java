package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.AppointmentKind;
import com.dps.teknokent.domain.AppointmentStatus;
import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.UserRole;

/**
 * Frontend Appointment: one booked session in the student workspace's Randevularım and Ana Sayfa. {@code side} is the
 * viewer's side, read from the request (MENTOR when they are its mentor), never from the account.
 */
public record AppointmentResponse(
		UUID id,
		UUID requestId,
		AppointmentKind kind,
		UserRole side,
		AppointmentStatus status,
		@Nullable PeerTopicCategory category,
		String topic,
		Counterpart counterpart,
		Instant startsAt,
		Instant endsAt,
		@Nullable String place,
		@Nullable String onlineUrl,
		/* Online or face to face, when the session names one (peer sessions picked since the choice existed). */
		@Nullable PeerMeetingFormat format,
		@Nullable Time alternative,
		@Nullable String rejectReason,
		/* Null where the session can't be recorded and nothing recorded is stored. */
		@Nullable Recording recording,
		/* Null for a sent request that is not a session yet. */
		@Nullable Outcome outcome) {

	public record Counterpart(UUID userId, String fullName, @Nullable String title, @Nullable String department) {
	}

	public record Time(Instant startsAt, Instant endsAt) {
	}

	/**
	 * How a session went, as far as anyone said. {@code heldAt}: the mentor's "Görüşme yapıldı". {@code noShowAt}: the
	 * mentor's "Gelmedi". The two are never both set. {@code rated}: the viewer has rated the session (once only).
	 * {@code reportSent}: the mentor's report on it is sent (in review or approved), so neither mark can be undone.
	 */
	public record Outcome(@Nullable Instant heldAt, @Nullable Instant noShowAt, boolean rated, boolean reportSent) {
	}

	/**
	 * A peer session's recording. {@code changeable}: the viewer may give or take back consent now (before the start,
	 * until the bot joins). {@code withinHours}: the session falls inside the bot's hours, so it can be recorded at
	 * all.
	 * {@code sharedRoom}: another meeting near its time uses the same Meet link, so it can't be recorded until it has
	 * one of its own. {@code mine} and {@code theirs}: who has agreed; the bot is sent only when both have.
	 * {@code missed}: both agreed, the session is over and no transcript came, so the bot couldn't join or record it.
	 * {@code expired}: the retention period after the session is over, so anything recorded has been deleted.
	 * {@code stoppable}: the bot is in the room, and either person may send it out. {@code stopped}: one of them did;
	 * what it heard until then is kept. {@code deletable}: either may delete the recording. {@code deleted}: one of
	 * them did, so nothing of it is shown. {@code transcriptRetrying}: the provider could not hand the transcript over
	 * yet and it is asked for again. {@code transcriptFailed}: those tries were given up, about five days after the
	 * session.
	 */
	public record Recording(
			boolean changeable,
			boolean withinHours,
			boolean sharedRoom,
			boolean mine,
			boolean theirs,
			boolean transcriptReady,
			boolean reportReady,
			boolean missed,
			boolean expired,
			boolean stoppable,
			boolean stopped,
			boolean deletable,
			boolean deleted,
			boolean transcriptRetrying,
			boolean transcriptFailed) {
	}
}
