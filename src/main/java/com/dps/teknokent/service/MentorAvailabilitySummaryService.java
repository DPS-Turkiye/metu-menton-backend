package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Predicate;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.dto.responses.PersonSummaryResponse;
import com.dps.teknokent.repository.MentorAvailabilityExceptionRepository;
import com.dps.teknokent.repository.MentorAvailabilityRuleRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.util.MeetingSlotTimes;

/**
 * A mentor's availability as the profile summary shows it. Days off older than today (in the app's zone), past slots
 * and taken slots (booked, or held by an open peer request) are left out; the mentor's reason for a day off stays
 * private.
 */
@Service
public class MentorAvailabilitySummaryService {

	private static final int EXTRA_SLOT_LIMIT = 10;

	private final MentorAvailabilityRuleRepository ruleRepository;
	private final MentorAvailabilityExceptionRepository exceptionRepository;
	private final MentorAvailabilitySlotRepository slotRepository;
	private final MentorSlotHolds mentorSlotHolds;
	private final Clock clock;

	@Autowired
	public MentorAvailabilitySummaryService(MentorAvailabilityRuleRepository ruleRepository,
			MentorAvailabilityExceptionRepository exceptionRepository, MentorAvailabilitySlotRepository slotRepository,
			MentorSlotHolds mentorSlotHolds) {
		this(ruleRepository, exceptionRepository, slotRepository, mentorSlotHolds, Clock.systemUTC());
	}

	MentorAvailabilitySummaryService(MentorAvailabilityRuleRepository ruleRepository,
			MentorAvailabilityExceptionRepository exceptionRepository, MentorAvailabilitySlotRepository slotRepository,
			MentorSlotHolds mentorSlotHolds, Clock clock) {
		this.ruleRepository = ruleRepository;
		this.exceptionRepository = exceptionRepository;
		this.slotRepository = slotRepository;
		this.mentorSlotHolds = mentorSlotHolds;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public PersonSummaryResponse.Availability of(UUID mentorId) {
		Instant now = clock.instant();
		LocalDate today = LocalDate.ofInstant(now, MeetingSlotTimes.APP_ZONE);
		Predicate<Instant> taken = mentorSlotHolds.takenFor(mentorId);
		return new PersonSummaryResponse.Availability(
				ruleRepository.findByMentorIdOrderByDayOfWeekAscStartTimeAsc(mentorId).stream()
						.map(rule -> new PersonSummaryResponse.WeeklyWindow(rule.day(), rule.getStartTime(),
								rule.getEndTime()))
						.toList(),
				exceptionRepository.findByMentorIdAndEndsOnGreaterThanEqualOrderByStartsOnAsc(mentorId, today).stream()
						.map(dayOff -> new PersonSummaryResponse.DayOff(dayOff.getStartsOn(), dayOff.getEndsOn()))
						.toList(),
				slotRepository.findTop20ByMentorIdAndRuleIsNullAndStartsAtAfterOrderByStartsAtAsc(mentorId, now)
						.stream()
						.filter(slot -> !taken.test(slot.getStartsAt()))
						.limit(EXTRA_SLOT_LIMIT)
						.map(slot -> new PersonSummaryResponse.ExtraSlot(slot.getStartsAt(), slot.getDurationMinutes()))
						.toList());
	}
}
