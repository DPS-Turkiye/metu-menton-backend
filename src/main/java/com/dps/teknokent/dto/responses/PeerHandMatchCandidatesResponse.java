package com.dps.teknokent.dto.responses;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.PeerTopicCategory;

/**
 * Who a coordinator may pair in one program: its students and its peer mentors, with what the "Yeni eşleşme" screen
 * warns about. Names and departments only, never an e-mail address.
 */
public record PeerHandMatchCandidatesResponse(
		List<PeerTopicCategory> categories,
		List<Student> students,
		List<Mentor> mentors) {

	/** {@code activeMatches}: accepted peer matches as the mentee; {@code openRequests}: requests still unanswered. */
	public record Student(UUID id, String fullName, @Nullable String department, int activeMatches,
			int openRequests) {
	}

	/** {@code categories}: the program's active categories the mentor lists. */
	public record Mentor(UUID id, String fullName, @Nullable String department, List<PeerTopicCategory> categories,
			@Nullable Integer menteeCapacity, long activeMentees, boolean acceptingRequests) {
	}
}
