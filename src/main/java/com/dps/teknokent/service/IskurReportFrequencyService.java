package com.dps.teknokent.service;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.IskurReportFrequency;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.dto.responses.IskurReportFrequencyResponse;
import com.dps.teknokent.entity.IskurReportFrequencyChange;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.IskurReportFrequencyRepository;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * The program's choice of how team members send their work log (Arya, 28 Dec). A choice starts on the next Monday, so
 * no
 * week is half one way and half the other.
 */
@Service
@RequiredArgsConstructor
public class IskurReportFrequencyService {

	private final IskurLeaderReviewService reviews;
	private final IskurReportFrequencyRepository changes;
	private final PeerReportCalendar calendar;

	@Transactional(readOnly = true)
	public IskurReportFrequencyResponse frequency(UUID actorId, UUID programId) {
		return response(reviews.requireCoordinated(actorId, programId).getId());
	}

	/** Replaces a choice still waiting for its Monday; choosing today's option again takes that choice back. */
	@Transactional
	public IskurReportFrequencyResponse choose(UUID actorId, UUID programId, IskurReportFrequency frequency) {
		Program program = reviews.requireCoordinated(actorId, programId);
		if (program.getStatus() == ProgramStatus.COMPLETED) {
			throw new InvalidRequestException(Texts.forRequest("error.iskurProgramArchived"));
		}
		LocalDate thisWeek = calendar.weekStartOf(calendar.today());
		IskurReportTimeline timeline = IskurReportTimeline.of(changes, programId);
		IskurReportFrequencyChange waiting = timeline.after(thisWeek);
		if (timeline.on(thisWeek) == frequency) {
			if (waiting != null) {
				changes.delete(waiting);
				changes.flush();
			}
			return response(programId);
		}
		IskurReportFrequencyChange change = waiting != null ? waiting
				: new IskurReportFrequencyChange(programId, thisWeek.plusDays(7));
		change.choose(frequency, actorId, calendar.now());
		IskurWorkWeekService.savedOrConflict(() -> changes.saveAndFlush(change));
		return response(programId);
	}

	private IskurReportFrequencyResponse response(UUID programId) {
		LocalDate thisWeek = calendar.weekStartOf(calendar.today());
		IskurReportTimeline timeline = IskurReportTimeline.of(changes, programId);
		return new IskurReportFrequencyResponse(timeline.on(thisWeek),
				IskurWorkWeekService.upcoming(timeline, thisWeek), thisWeek.plusDays(7));
	}
}
