package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerSessionState;
import com.dps.teknokent.domain.PeerTopicCategory;

/**
 * One peer match in the coordinator's Mentorluklarım: a peer-mentoring request the mentor accepted, with every session
 * booked on it, newest first. No free text of either student is in it: the request's summary and the reason a match
 * was ended stay with their owners.
 *
 * <p>{@code ended}: the mentor or the mentee ended the mentoring, at {@code endedAt}. {@code sessions} is empty while
 * no session has been booked yet.
 */
public record CoordinatorPeerMatchResponse(
		UUID requestId,
		UUID programId,
		String programName,
		ProgramPeerSessionsResponse.Person mentor,
		ProgramPeerSessionsResponse.Person mentee,
		@Nullable PeerTopicCategory category,
		@Nullable PeerMeetingFormat format,
		@Nullable Instant matchedAt,
		boolean ended,
		@Nullable Instant endedAt,
		boolean matchedByCoordinator,
		@Nullable Instant proposedAt,
		List<Session> sessions) {

	/** A session of the match, in the state the program report's Görüşmeler list gives it. */
	public record Session(UUID meetingId, Instant scheduledAt, int durationMinutes, PeerSessionState state) {
	}
}
