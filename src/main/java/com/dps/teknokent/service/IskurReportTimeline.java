package com.dps.teknokent.service;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.IskurReportFrequency;
import com.dps.teknokent.entity.IskurReportFrequencyChange;
import com.dps.teknokent.repository.IskurReportFrequencyRepository;

/** One program's report frequency over time, oldest change first. Weekly until the first change. */
record IskurReportTimeline(List<IskurReportFrequencyChange> changes) {

	static IskurReportTimeline of(IskurReportFrequencyRepository repository, UUID programId) {
		return new IskurReportTimeline(repository.findByProgramIdOrderByEffectiveFromAsc(programId));
	}

	/** The option the week of {@code monday} follows, whenever it is sent. */
	IskurReportFrequency on(LocalDate monday) {
		return changes.stream()
				.filter(change -> !change.getEffectiveFrom().isAfter(monday))
				.reduce((earlier, later) -> later)
				.map(IskurReportFrequencyChange::getFrequency)
				.orElse(IskurReportFrequency.WEEKLY);
	}

	/** The change still to come after the week of {@code monday}. */
	@Nullable
	IskurReportFrequencyChange after(LocalDate monday) {
		return changes.stream().filter(change -> change.getEffectiveFrom().isAfter(monday)).findFirst().orElse(null);
	}
}
