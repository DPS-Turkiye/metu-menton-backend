package com.dps.teknokent.dto.responses;

import java.util.List;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.PeerTopicLevel;

/** "Bana uygun mentoru bul": the best few of a student's peer mentors for one topic (frontend PeerMentorMatches). */
public record PeerMentorMatchResponse(
		/* How many mentors match in all; mentors holds only the best of them. */
		int total,
		List<Match> mentors,
		/* The program's other topics with a mentor this student could ask now. */
		List<PeerCategoryCountResponse> otherTopics) {

	/** Why this mentor: only what their own public profile says. */
	public record Match(
			PeerMentorCardResponse mentor,
			/* The asked sub-topics this mentor offers. */
			List<String> subTopics,
			/* The level the mentor gave themselves in the topic. */
			@Nullable PeerTopicLevel level) {
	}
}
