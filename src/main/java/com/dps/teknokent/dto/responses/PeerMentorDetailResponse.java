package com.dps.teknokent.dto.responses;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.PeerTopicLevel;

/**
 * One peer mentor's profile page as a student of the same program sees it (frontend PeerMentorDetail): the card, plus
 * what the wizard published and the weekly hours. Never the e-mail address or the mentor's other programs.
 */
public record PeerMentorDetailResponse(
		UUID mentorId,
		String fullName,
		@Nullable String department,
		Integer classYear,
		List<PeerTopicCategory> categories,
		String helpWith,
		List<String> recommendationReasons,
		boolean capacityFull,
		boolean acceptingRequests,
		List<PublicBadgeResponse> badges,
		boolean availableThisWeek,
		List<String> subTopics,
		List<String> strongCourses,
		List<String> projects,
		@Nullable String erasmus,
		@Nullable String linkedinUrl,
		List<MentorAvailabilityRuleResponse> weeklyHours,
		/* Levels for the categories on the card only. */
		Map<PeerTopicCategory, PeerTopicLevel> levels,
		List<PeerExperienceCardResponse> experiences,
		/* Where the mentor meets face to face; null: online only. */
		@Nullable String meetingPlace) {

	public static PeerMentorDetailResponse of(PeerMentorCardResponse card, MentorProfileResponse profile,
			@Nullable String linkedinUrl, List<MentorAvailabilityRuleResponse> weeklyHours,
			Map<PeerTopicCategory, PeerTopicLevel> levels, List<PeerExperienceCardResponse> experiences) {
		StudentProfileResponse studies = profile.studentProfile();
		return new PeerMentorDetailResponse(card.mentorId(), card.fullName(), card.department(), card.classYear(),
				card.categories(), card.helpWith(), card.recommendationReasons(), card.capacityFull(),
				card.acceptingRequests(), card.badges(),
				card.availableThisWeek(),
				profile.offerings() == null ? List.of() : List.copyOf(profile.offerings()),
				studies == null ? List.of() : studies.strongCourses(),
				studies == null ? List.of() : studies.projects(),
				studies == null ? null : studies.erasmus(),
				linkedinUrl,
				List.copyOf(weeklyHours),
				Map.copyOf(levels),
				List.copyOf(experiences),
				card.meetingPlace());
	}
}
