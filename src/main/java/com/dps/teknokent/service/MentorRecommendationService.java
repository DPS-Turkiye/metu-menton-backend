package com.dps.teknokent.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.dps.teknokent.config.AiProperties;
import com.dps.teknokent.domain.AiFeature;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorMatchingMethod;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.dto.requests.RecommendMentorsRequest;
import com.dps.teknokent.dto.responses.MentorEvidenceResponse;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.dto.responses.MentorRecommendationResult;
import com.dps.teknokent.dto.responses.StudentProfileResponse;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class MentorRecommendationService {
	private static final Set<String> MATCH_STOP_WORDS = Set.of(
			"bir", "bu", "icin", "için", "ile", "ve", "veya", "talep", "destek", "istiyoruz",
			"konusunda", "alanında", "startup", "girişim");
	private static final Map<String, String> MATCH_CONCEPTS = Map.ofEntries(
			Map.entry("kullanıcı", "user"), Map.entry("araştırma", "research"),
			Map.entry("araştırması", "research"), Map.entry("sağlık", "health"),
			Map.entry("teknoloji", "technology"), Map.entry("teknolojileri", "technology"),
			Map.entry("yazılım", "software"), Map.entry("yapay", "ai"), Map.entry("zeka", "ai"),
			Map.entry("fiyatlandırma", "pricing"), Map.entry("yatırım", "investment"),
			Map.entry("fonlama", "fundraising"), Map.entry("finansal", "financial"),
			Map.entry("hukuk", "legal"), Map.entry("veri", "data"), Map.entry("gizlilik", "privacy"),
			Map.entry("gizliliği", "privacy"), Map.entry("fikri", "intellectual"),
			Map.entry("mülkiyet", "property"), Map.entry("hibe", "grants"),
			Map.entry("iklim", "climate"), Map.entry("sürdürülebilirlik", "sustainability"),
			Map.entry("üretim", "manufacturing"), Map.entry("tedarik", "supply"),
			Map.entry("zinciri", "chain"));

	/** Words a student uses when they want help going abroad, matched against a mentor's Erasmus experience. */
	private static final Set<String> ABROAD_WORDS = Set.of("erasmus", "yurt", "dışı", "abroad", "exchange", "değişim");

	private final MentorProfileService mentorProfileService;
	private final PgVectorMentorRetrievalService pgVectorRetrievalService;
	private final MenteeProgramService menteeProgramService;
	private final AiFeatures aiFeatures;
	// The same settings AiProviderClient sends with, so the shortlist is labelled and cached under the provider and
	// model that actually produced the embeddings.
	private final AiProperties aiProperties;
	private final MentorEmailAccess mentorEmailAccess;

	public MentorRecommendationResult recommend(RecommendMentorsRequest request) {
		return rank(request, request.excludedMentorId() == null
				? mentorProfileService.findAll()
				: mentorProfileService.findAllExcept(request.excludedMentorId()));
	}

	/**
	 * What a mentee is offered: ranked among their program's accepted mentors when they are in a program, with
	 * e-mails only where {@link MentorEmailAccess} allows.
	 */
	public MentorRecommendationResult recommendFor(UUID actorId, RecommendMentorsRequest request) {
		return mentorEmailAccess.asSeenBy(actorId, rankFor(actorId, request));
	}

	private MentorRecommendationResult rankFor(UUID actorId, RecommendMentorsRequest request) {
		return menteeProgramService.reachableMentorIds(actorId)
				.map(ids -> {
					Set<UUID> pool = new HashSet<>(ids);
					if (request.excludedMentorId() != null) {
						pool.remove(request.excludedMentorId());
					}
					return recommendAmong(request, pool);
				})
				.orElseGet(() -> recommend(request));
	}

	/** Ranks only {@code mentorIds}: a program's mentor pool when a coordinator matches one of its teams. */
	public MentorRecommendationResult recommendAmong(RecommendMentorsRequest request, Collection<UUID> mentorIds) {
		return rank(request, poolProfiles(mentorIds));
	}

	/** The profiles of {@code mentorIds}, unranked, for picking a mentor by hand. */
	public List<MentorProfileResponse> poolProfiles(Collection<UUID> mentorIds) {
		return mentorProfileService.findAll().stream().filter(mentor -> mentorIds.contains(mentor.id())).toList();
	}

	private MentorRecommendationResult rank(RecommendMentorsRequest request, List<MentorProfileResponse> mentors) {
		if (mentors.isEmpty()) {
			return new MentorRecommendationResult(MentorMatchingMethod.DETERMINISTIC, null, Instant.now(), List.of());
		}
		List<MentorProfileResponse> candidates = mentors;
		boolean vectorRetrieved = false;
		try {
			if (aiFeatures.isEnabled(AiFeature.MATCHING)) {
				candidates = pgVectorRetrievalService.shortlist(
						queryText(request), mentors, normalizedProvider(), embeddingModel(), 15);
				vectorRetrieved = true;
			}
		} catch (Exception exception) {
			log.warn(
					"Semantic mentor retrieval failed; using deterministic fallback. "
							+ "provider={}, model={}, mentorCount={}, errorType={}, errorMessage={}",
					normalizedProvider(), embeddingModel(), mentors.size(),
					exception.getClass().getSimpleName(), exception.getMessage());
			log.debug("Semantic mentor retrieval failure details", exception);
		}
		if (vectorRetrieved) {
			return new MentorRecommendationResult(MentorMatchingMethod.PGVECTOR_SEMANTIC,
					normalizedProvider() + ":" + embeddingModel(), Instant.now(), candidates.stream()
							.limit(5).map(mentor -> withReasons(request, mentor, fallbackReasons(request, mentor)))
							.toList());
		}
		return new MentorRecommendationResult(
				MentorMatchingMethod.DETERMINISTIC, "keyword-overlap-v1", Instant.now(),
				deterministicRank(request, mentors));
	}

	private String queryText(RecommendMentorsRequest request) {
		return String.join("\n",
				"Destek alanı: " + request.supportArea(),
				"Talep özeti: " + request.summary(),
				"Sektör: " + value(request.startupSector()),
				"Aşama: " + value(request.startupStage()),
				"Girişim: " + value(request.startupSummary()),
				"Teknolojiler: " + String.join(", ",
						request.startupTechnologies() == null ? List.of() : request.startupTechnologies()));
	}

	private List<MentorProfileResponse> deterministicRank(
			RecommendMentorsRequest request, List<MentorProfileResponse> mentors) {
		Set<String> query = meaningfulTokens(request.supportArea() + " " + request.summary() + " "
				+ value(request.startupSector()) + " " + value(request.startupSummary()) + " "
				+ String.join(" ", request.startupTechnologies() == null ? List.of() : request.startupTechnologies()));
		return mentors.stream()
				.sorted(Comparator.<MentorProfileResponse>comparingInt(mentor -> overlap(query, mentor)).reversed()
						.thenComparing(MentorProfileResponse::fullName))
				.limit(5)
				.map(mentor -> withReasons(request, mentor, fallbackReasons(request, mentor)))
				.toList();
	}

	private int overlap(Set<String> query, MentorProfileResponse mentor) {
		String confirmedEvidence = mentor.recommendationEvidence().stream()
				.map(item -> item.category() + " " + item.claim() + " " + item.quote())
				.collect(Collectors.joining(" "));
		Set<String> mentorTokens = meaningfulTokens(
				String.join(" ", mentor.specialties()) + " " + mentor.sectorExperience()
						+ " " + mentor.professionalTitle() + " " + confirmedEvidence + " " + studentText(mentor));
		return (int) query.stream().filter(mentorTokens::contains).count();
	}

	private List<String> fallbackReasons(RecommendMentorsRequest request, MentorProfileResponse mentor) {
		List<String> reasons = new ArrayList<>(requestSpecificReasons(request, mentor));
		if (reasons.isEmpty()) {
			reasons.add(Texts.forRequest("match.reason.closeExpertise", request.supportArea()));
		}
		return reasons.stream().limit(3).toList();
	}

	private List<String> requestSpecificReasons(RecommendMentorsRequest request, MentorProfileResponse mentor) {
		List<String> reasons = new ArrayList<>();
		Set<String> requestTokens = meaningfulTokens(request.supportArea() + " " + request.summary() + " "
				+ value(request.startupSector()) + " " + value(request.startupSummary()) + " "
				+ String.join(" ", request.startupTechnologies() == null ? List.of() : request.startupTechnologies()));

		mentor.specialties().stream()
				.filter(specialty -> overlaps(requestTokens, specialty))
				.sorted(Comparator.<String>comparingInt(specialty -> matchingTokenCount(requestTokens, specialty))
						.reversed()
						.thenComparing(String.CASE_INSENSITIVE_ORDER))
				.limit(2)
				.forEach(specialty -> reasons.add(Texts.forRequest("match.reason.specialty", specialty)));

		if (mentor.studentProfile() != null) {
			studentReasons(requestTokens, mentor.studentProfile()).stream()
					.limit(3 - reasons.size())
					.forEach(reasons::add);
		}

		if (reasons.size() < 3) {
			sectorSegments(mentor.sectorExperience()).stream()
					.filter(sector -> overlaps(requestTokens, sector))
					.findFirst()
					.ifPresent(sector -> reasons.add(Texts.forRequest("match.reason.sector", sector)));
		}
		if (reasons.size() < 3 && hasStartupStageExperience(request, mentor)) {
			reasons.add(Texts.forRequest("match.reason.stage", value(request.startupStage())));
		}
		if (reasons.size() < 3 && isMeetingModeCompatible(request.meetingMode(), mentor.meetingMode())) {
			reasons.add(Texts.forRequest("match.reason.meetingMode", meetingModeLabel(request.meetingMode())));
		}
		if (reasons.size() < 3 && isAvailableForUrgency(request.urgency(), mentor.availabilityLabel())) {
			reasons.add(Texts.forRequest("match.reason.timing", mentor.availabilityLabel()));
		}
		return reasons.stream().distinct().limit(3).toList();
	}

	/** A student mentor's own reasons: a strong course, a similar project, or Erasmus for a student going abroad. */
	private List<String> studentReasons(Set<String> requestTokens, StudentProfileResponse student) {
		List<String> reasons = new ArrayList<>();
		student.strongCourses().stream()
				.filter(course -> overlaps(requestTokens, course))
				.findFirst()
				.ifPresent(course -> reasons.add(Texts.forRequest("match.reason.course", course)));
		student.projects().stream()
				.filter(project -> overlaps(requestTokens, project))
				.findFirst()
				.ifPresent(project -> reasons.add(Texts.forRequest("match.reason.project", project)));
		if (student.erasmus() != null && requestTokens.stream().anyMatch(ABROAD_WORDS::contains)) {
			reasons.add(Texts.forRequest("match.reason.erasmus", student.erasmus()));
		}
		return reasons;
	}

	private String studentText(MentorProfileResponse mentor) {
		return mentor.studentProfile() == null ? "" : mentor.studentProfile().matchingText();
	}

	private boolean overlaps(Set<String> requestTokens, String candidate) {
		return matchingTokenCount(requestTokens, candidate) > 0;
	}

	private int matchingTokenCount(Set<String> requestTokens, String candidate) {
		return (int) meaningfulTokens(candidate).stream().filter(requestTokens::contains).count();
	}

	private List<String> sectorSegments(String sectors) {
		return Arrays.stream(value(sectors).split("[,/&]"))
				.map(String::trim)
				.filter(segment -> !segment.isBlank())
				.toList();
	}

	private boolean hasStartupStageExperience(RecommendMentorsRequest request, MentorProfileResponse mentor) {
		String stage = value(request.startupStage()).trim();
		return !stage.isBlank() && mentor.startupStages().toLowerCase(Locale.ROOT)
				.contains(stage.toLowerCase(Locale.ROOT));
	}

	private boolean isMeetingModeCompatible(MeetingMode requestedMode, String mentorMode) {
		String normalizedMentorMode = value(mentorMode).toLowerCase(Locale.forLanguageTag("tr"));
		if (requestedMode == null) {
			return false;
		}
		return switch (requestedMode) {
		case ONLINE -> normalizedMentorMode.contains("online");
		case IN_PERSON -> normalizedMentorMode.contains("yüz yüze");
		case NO_PREFERENCE -> false;
		};
	}

	private String meetingModeLabel(MeetingMode requestedMode) {
		return Texts.forRequest(requestedMode == MeetingMode.IN_PERSON ? "match.mode.inPerson" : "match.mode.online");
	}

	private boolean isAvailableForUrgency(MentorshipRequestUrgency urgency, String availability) {
		String normalizedAvailability = value(availability).toLowerCase(Locale.forLanguageTag("tr"));
		if (urgency == null) {
			return false;
		}
		return switch (urgency) {
		case THIS_WEEK -> normalizedAvailability.contains("bu hafta");
		case NEXT_TWO_WEEKS -> normalizedAvailability.contains("bu hafta")
				|| normalizedAvailability.contains("gelecek hafta")
				|| normalizedAvailability.contains("iki hafta");
		case THIS_MONTH, NOT_URGENT -> false;
		};
	}

	private MentorProfileResponse withReasons(
			RecommendMentorsRequest request, MentorProfileResponse mentor, List<String> reasons) {
		return mentor.withRecommendation(reasons, selectEvidence(request, mentor.recommendationEvidence()));
	}

	private List<MentorEvidenceResponse> selectEvidence(
			RecommendMentorsRequest request, List<MentorEvidenceResponse> confirmedEvidence) {
		Set<String> requestTokens = meaningfulTokens(request.supportArea() + " " + request.summary() + " "
				+ value(request.startupSector()) + " " + value(request.startupSummary()) + " "
				+ String.join(" ", request.startupTechnologies() == null ? List.of() : request.startupTechnologies()));
		return confirmedEvidence.stream()
				.map(item -> Map.entry(item, matchingTokenCount(requestTokens,
						item.category() + " " + item.claim() + " " + item.quote())))
				.filter(entry -> entry.getValue() > 0)
				.sorted(Map.Entry.<MentorEvidenceResponse, Integer>comparingByValue().reversed()
						.thenComparing(entry -> entry.getKey().claim(), String.CASE_INSENSITIVE_ORDER))
				.limit(2)
				.map(Map.Entry::getKey)
				.toList();
	}

	private String value(String input) {
		return input == null ? "" : input;
	}

	private String normalizedProvider() {
		return aiProperties.provider().wireName();
	}

	private String embeddingModel() {
		return aiProperties.embeddingModel();
	}

	private Set<String> tokens(String text) {
		return Arrays.stream(value(text).toLowerCase(Locale.forLanguageTag("tr"))
				.replaceAll("[^\\p{L}\\p{N}]+", " ").trim().split("\\s+"))
				.filter(token -> !token.isBlank())
				.collect(Collectors.toSet());
	}

	private Set<String> meaningfulTokens(String text) {
		return tokens(text).stream()
				.filter(token -> token.length() >= 3)
				.filter(token -> !MATCH_STOP_WORDS.contains(token))
				.map(token -> MATCH_CONCEPTS.getOrDefault(token, token))
				.collect(Collectors.toSet());
	}
}
