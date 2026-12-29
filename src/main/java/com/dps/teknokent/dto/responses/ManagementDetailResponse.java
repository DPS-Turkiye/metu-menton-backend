package com.dps.teknokent.dto.responses;

import java.time.LocalDate;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.IskurTaskKind;
import com.dps.teknokent.domain.IskurTaskState;
import com.dps.teknokent.domain.PeerTopicCategory;

/**
 * Detay listesi: who is behind a management summary's sessions and tasks, by name. Its rows add up to the summary of
 * the same days. It has no e-mails, notes, ratings or descriptions, so they cannot reach the file.
 *
 * @param tasks null when the program has no İŞKUR or the reader does not run it
 */
public record ManagementDetailResponse(LocalDate from, LocalDate to, List<MentorTopic> mentorships,
		@Nullable Tasks tasks) {

	/** What one mentor held on one topic; {@code category} is null for the sessions without one. */
	public record MentorTopic(@Nullable String mentor, @Nullable PeerTopicCategory category, int sessions,
			int minutes) {
	}

	/** {@code everyTeam} is false when the reader oversees only some of the program's units, and these are theirs. */
	public record Tasks(boolean everyTeam, List<Task> rows) {
	}

	/** {@code completedOn} and {@code minutes} are null unless the task was done in the period. */
	public record Task(
			@Nullable String student,
			String team,
			String title,
			IskurTaskKind kind,
			LocalDate dueDate,
			IskurTaskState state,
			@Nullable LocalDate completedOn,
			@Nullable Integer minutes) {
	}
}
