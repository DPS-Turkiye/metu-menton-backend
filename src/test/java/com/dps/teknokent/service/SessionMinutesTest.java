package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import java.util.function.ToIntFunction;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.PeerReportStatus;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.PeerMeetingReport;
import com.dps.teknokent.repository.PeerMeetingReportRepository;

class SessionMinutesTest {

	private final PeerMeetingReportRepository reports = mock(PeerMeetingReportRepository.class);
	private final SessionMinutes sessionMinutes = new SessionMinutes(reports);

	@Test
	void aSentReportsLengthReplacesThePlannedOneWithoutPreparationAndFollowUp() {
		Meeting inReview = meeting(60);
		Meeting approved = meeting(30);
		when(reports.findByMeetingIdIn(List.of(inReview.getId(), approved.getId()))).thenReturn(List.of(
				report(inReview, PeerReportStatus.IN_REVIEW, 50), report(approved, PeerReportStatus.APPROVED, 75)));

		ToIntFunction<Meeting> minutes = sessionMinutes.of(List.of(inReview, approved));

		assertThat(minutes.applyAsInt(inReview)).isEqualTo(50);
		assertThat(minutes.applyAsInt(approved)).isEqualTo(75);
	}

	@Test
	void thePlannedLengthStandsWithoutASentReportThatGivesOne() {
		Meeting drafted = meeting(60);
		Meeting sentBack = meeting(45);
		Meeting withoutLength = meeting(30);
		Meeting unreported = meeting(20);
		Meeting unplanned = meeting(null);
		List<Meeting> all = List.of(drafted, sentBack, withoutLength, unreported, unplanned);
		when(reports.findByMeetingIdIn(all.stream().map(Meeting::getId).toList())).thenReturn(List.of(
				report(drafted, PeerReportStatus.DRAFT, 90), report(sentBack, PeerReportStatus.REVISION_REQUESTED, 90),
				report(withoutLength, PeerReportStatus.APPROVED, null)));

		ToIntFunction<Meeting> minutes = sessionMinutes.of(all);

		assertThat(all.stream().map(minutes::applyAsInt)).containsExactly(60, 45, 30, 20, 0);
	}

	@Test
	void asksForNoReportsWhenThereAreNoMeetings() {
		sessionMinutes.of(List.of());

		verifyNoInteractions(reports);
	}

	private static Meeting meeting(Integer plannedMinutes) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setDurationMinutes(plannedMinutes);
		return meeting;
	}

	private static PeerMeetingReport report(Meeting meeting, PeerReportStatus status, Integer actualMinutes) {
		PeerMeetingReport report = new PeerMeetingReport();
		report.setMeetingId(meeting.getId());
		report.setStatus(status);
		report.setActualDurationMinutes(actualMinutes);
		report.setPreparationMinutes(10);
		report.setFollowUpMinutes(5);
		return report;
	}
}
