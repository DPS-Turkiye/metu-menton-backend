package com.dps.teknokent.service;

import java.text.Collator;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToIntFunction;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.dto.responses.ManagementDetailResponse;
import com.dps.teknokent.dto.responses.ManagementDetailResponse.MentorTopic;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;

import lombok.RequiredArgsConstructor;

/** Detay listesi: the people behind a management summary, for whoever may read the summary. */
@Service
@RequiredArgsConstructor
public class ManagementDetailService {

	private static final Collator TURKISH_ORDER = Collator.getInstance(Locale.forLanguageTag("tr"));

	private final ManagementSummaryService summaries;
	private final ProgramReportService reports;
	private final IskurSummaryService iskurSummary;
	private final DomainLookupService domainLookupService;
	private final SessionMinutes sessionMinutes;
	private final PeerReportCalendar calendar;

	/** {@code from} and {@code to} are inclusive days in the app's time zone; the current month when left out. */
	@Transactional(readOnly = true)
	public ManagementDetailResponse detail(UUID actorId, UUID programId, @Nullable LocalDate from,
			@Nullable LocalDate to) {
		Instant now = calendar.now();
		SummaryPeriod period = summaries.readablePeriod(actorId, programId, from, to, now);
		AppUser actor = domainLookupService.requireUser(actorId);
		return new ManagementDetailResponse(period.from(), period.to(), mentorships(period, now),
				iskurSummary.namedTasks(actor, period, now));
	}

	/** By name, not by count: this is a list, not a ranking. */
	static Comparator<@Nullable String> byName() {
		return Comparator.nullsLast((first, second) -> TURKISH_ORDER.compare(first, second));
	}

	private List<MentorTopic> mentorships(SummaryPeriod period, Instant now) {
		if (!period.insideProgram()) {
			return List.of();
		}
		List<Meeting> held = reports.heldPeerSessionsIn(period.program(), period.from(), period.last());
		ToIntFunction<Meeting> minutesOf = sessionMinutes.of(held);
		Map<@Nullable UUID, List<Meeting>> byMentor = new HashMap<>();
		for (Meeting meeting : held) {
			AppUser mentor = meeting.getMentor();
			byMentor.computeIfAbsent(mentor == null ? null : mentor.getId(), key -> new ArrayList<>()).add(meeting);
		}
		return byMentor.values().stream()
				.sorted(Comparator.comparing(ManagementDetailService::mentorOf, byName()))
				.flatMap(sessions -> ManagementSummaryService.topics(sessions, minutesOf, now).stream()
						.filter(topic -> topic.sessions() > 0)
						.map(topic -> new MentorTopic(mentorOf(sessions), topic.category(), topic.sessions(),
								topic.minutes())))
				.toList();
	}

	private static @Nullable String mentorOf(List<Meeting> sessions) {
		AppUser mentor = sessions.getFirst().getMentor();
		return mentor == null ? null : mentor.getFullName();
	}
}
