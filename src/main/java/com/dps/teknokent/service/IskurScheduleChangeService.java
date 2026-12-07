package com.dps.teknokent.service;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.dto.requests.IskurDayCountRequest;
import com.dps.teknokent.dto.requests.IskurScheduleChangeRequest;
import com.dps.teknokent.dto.responses.IskurOnboardingResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurOnboarding;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurScheduleRange;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurOnboardingRepository;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
import com.dps.teknokent.repository.IskurUnitRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * A placed intern's work hours after placement. When their İŞKUR hours move, the Hocam hours move with them: the intern
 * spreads the same weekly total over other days or times themselves, and the coordinators are told. The number of work
 * days a week is the coordinators' to change (it moves the mentoring minimum and the İŞKUR terms), so the intern only
 * asks for it.
 */
@Service
@RequiredArgsConstructor
public class IskurScheduleChangeService {

	/** Each side of the hours in a notice, so a long old week cannot crowd the new one out of the body. */
	static final int HOURS_TEXT_MAX = 200;

	/** The {@code notification.body} column; the intern's name has no cap of its own, so the whole body is clipped. */
	static final int NOTICE_BODY_MAX = 500;

	private final IskurInternService interns;
	private final IskurOnboardingService onboardingService;
	private final IskurOnboardingRepository onboardings;
	private final IskurPlacementRepository placements;
	private final IskurTeamRepository teams;
	private final IskurUnitRepository units;
	private final ProgramCoordinatorRepository programCoordinators;
	private final AppUserRepository users;
	private final NotificationService notifications;

	/** Replaces the placed intern's ranges with ones that add up to the same week, and tells their coordinators. */
	@Transactional
	public IskurOnboardingResponse changeSchedule(UUID actorId, IskurScheduleChangeRequest request) {
		Program program = requireProgram(actorId);
		IskurPlacement placement = requirePlacement(program, actorId);
		// A coordinator can place an intern who never sent the form; the hours come from the form, so it goes first.
		IskurOnboarding form = onboardings.findForUpdate(program.getId(), actorId)
				.filter(IskurOnboarding::isSubmitted)
				.orElseThrow(() -> new ConflictException(Texts.forRequest("error.iskurScheduleNoForm")));
		Integer days = IskurOnboardingService.placedDays(placement, form);
		if (days == null) {
			throw new ConflictException(Texts.forRequest("error.iskurScheduleNotPlaced"));
		}
		List<IskurScheduleRange> next = IskurOnboardingService.ranges(request.schedule());
		IskurOnboardingService.requireScheduleFits(next, days);
		List<IskurScheduleRange> previous = List.copyOf(form.getRanges());
		form.setWeeklyDays(days.shortValue());
		if (sameRanges(previous, next)) {
			return onboardingService.get(actorId);
		}
		form.getRanges().clear();
		form.getRanges().addAll(next);
		form.setUpdatedAt(Instant.now());
		onboardings.save(form);
		String internName = internName(actorId);
		recipients(program, placement).forEach(coordinator -> notifications.create(coordinator,
				NotificationCategory.GENERAL, Texts.get(coordinator, "notification.iskurScheduleChanged.title"),
				TextUtils.clip(Texts.get(coordinator, "notification.iskurScheduleChanged.body", internName,
						TextUtils.clip(scheduleText(previous, coordinator.getPreferredLanguage()), HOURS_TEXT_MAX),
						TextUtils.clip(scheduleText(next, coordinator.getPreferredLanguage()), HOURS_TEXT_MAX)),
						NOTICE_BODY_MAX),
				href(program)));
		return onboardingService.get(actorId);
	}

	/** Asks the placed intern's coordinators for another number of work days a week; nothing changes until they do. */
	@Transactional
	public void askDayCount(UUID actorId, IskurDayCountRequest request) {
		Program program = requireProgram(actorId);
		IskurPlacement placement = requirePlacement(program, actorId);
		IskurOnboarding form = onboardings.findByProgramIdAndUserId(program.getId(), actorId).orElse(null);
		Integer current = IskurOnboardingService.placedDays(placement, form);
		int wanted = request.weeklyDays();
		if (current != null && current == wanted) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurDayCountSame", wanted));
		}
		String internName = internName(actorId);
		Object from = current == null ? "—" : current;
		recipients(program, placement).forEach(coordinator -> notifications.create(coordinator,
				NotificationCategory.GENERAL, Texts.get(coordinator, "notification.iskurDayCountAsked.title"),
				Texts.get(coordinator, "notification.iskurDayCountAsked.body", internName, from, wanted),
				href(program)));
	}

	/** A running İŞKUR program only: once it is completed the intern has no current program, and the hours stay. */
	private Program requireProgram(UUID actorId) {
		return interns.currentProgram(actorId)
				.orElseThrow(() -> new ResourceNotFoundException(Texts.forRequest("error.iskurNotAnIntern")));
	}

	/** Before placement the hours still change through the form itself. */
	private IskurPlacement requirePlacement(Program program, UUID userId) {
		return placements.findByProgramIdAndUserId(program.getId(), userId)
				.orElseThrow(() -> new ConflictException(Texts.forRequest("error.iskurScheduleNotPlaced")));
	}

	private List<AppUser> recipients(Program program, IskurPlacement placement) {
		return users.findAllById(IskurTeamChangeService.unitCoordinatorOrAll(program, placement.getTeamId(), teams,
				units, programCoordinators));
	}

	private String internName(UUID internId) {
		return users.findById(internId).map(AppUser::getFullName).orElse("");
	}

	private static String href(Program program) {
		return "/coordinator/programs/" + program.getId() + "/iskur";
	}

	private static boolean sameRanges(List<IskurScheduleRange> a, List<IskurScheduleRange> b) {
		if (a.size() != b.size()) {
			return false;
		}
		for (int index = 0; index < a.size(); index++) {
			IskurScheduleRange left = a.get(index);
			IskurScheduleRange right = b.get(index);
			if (left.getDayOfWeek() != right.getDayOfWeek() || left.getStartMinute() != right.getStartMinute()
					|| left.getEndMinute() != right.getEndMinute()) {
				return false;
			}
		}
		return true;
	}

	/** "Pzt 10:00–14:00, Sal 10:00–13:30" in the reader's language; the ranges come sorted. */
	static String scheduleText(List<IskurScheduleRange> ranges, @Nullable AppLanguage language) {
		Locale locale = (language == null ? AppLanguage.TR : language).locale();
		return ranges.stream()
				.map(range -> DayOfWeek.of(range.getDayOfWeek()).getDisplayName(TextStyle.SHORT, locale) + " "
						+ clock(range.getStartMinute()) + "–" + clock(range.getEndMinute()))
				.collect(Collectors.joining(", "));
	}

	private static String clock(int minute) {
		return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
	}
}
