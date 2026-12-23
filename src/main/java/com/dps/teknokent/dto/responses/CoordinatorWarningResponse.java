package com.dps.teknokent.dto.responses;

import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.CoordinatorWarningKind;

/**
 * One line of the coordinator home's warnings. {@code subjectKey} names it for "handled"; {@code person} is whom the
 * coordinator writes to: the student, or for an unanswered message the leader who owes the reply. {@code threshold} is
 * the program's setting the line was measured against (days, or a percentage for hours).
 * <ul>
 * <li>{@code INACTIVE_STUDENT}: {@code days} since the last login or activity.</li>
 * <li>{@code NO_SHOW}: {@code count} sessions marked "Gelmedi" in the last 14 days, {@code days} since the latest,
 * {@code relatedName} its mentor.</li>
 * <li>{@code ISKUR_HOURS_BEHIND}: {@code loggedMinutes} of team work in the week of {@code weekStart} against
 * {@code targetMinutes}.</li>
 * <li>{@code UNANSWERED_MESSAGE}: {@code count} member messages in a row with no reply, the oldest {@code days} old,
 * from {@code relatedName}; {@code teamName} is the team.</li>
 * </ul>
 */
public record CoordinatorWarningResponse(
		CoordinatorWarningKind kind,
		UUID programId,
		String programName,
		String subjectKey,
		Person person,
		int threshold,
		int days,
		int count,
		@Nullable LocalDate weekStart,
		int loggedMinutes,
		int targetMinutes,
		@Nullable String relatedName,
		@Nullable String teamName) {

	public record Person(UUID id, String fullName) {
	}
}
