package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * {@code teamCount}, {@code studentCount} and {@code mentorCount}: who the program's announcements reach today.
 * Students
 * are counted only in an ODTÜ program without İŞKUR.
 */
public record ProgramAnnouncementResponse(
		UUID id,
		UUID programId,
		@Nullable String programName,
		@Nullable String authorName,
		String body,
		Instant createdAt,
		int teamCount,
		int studentCount,
		int mentorCount) {
}
