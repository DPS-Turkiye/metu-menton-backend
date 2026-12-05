package com.dps.teknokent.service;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

import lombok.RequiredArgsConstructor;

/**
 * Where the edition records only by consent, the one check between a meeting and the transcript bot: the bot is sent
 * to, and a transcript or report stored for, a meeting both people agreed to record, never one that only has its
 * recording flag set (a guest copy, a meeting made through another endpoint, another meeting on the same Meet code).
 */
@Component
@RequiredArgsConstructor
public class RecordingConsentGate {

	private final EditionService editionService;
	private final MeetingRepository meetingRepository;

	public boolean mayRecord(Meeting meeting) {
		return !editionService.current().recordsOnlyByConsent() || bothAgreed(meeting);
	}

	/** The ids among {@code meetingIds} that may keep a transcript and report, in their given order. */
	public List<UUID> mayRecord(List<UUID> meetingIds) {
		if (!editionService.current().recordsOnlyByConsent() || meetingIds.isEmpty()) {
			return meetingIds;
		}
		Set<UUID> agreed = meetingRepository.findAllById(meetingIds).stream()
				.filter(RecordingConsentGate::bothAgreed)
				.map(Meeting::getId)
				.collect(Collectors.toSet());
		return meetingIds.stream().filter(agreed::contains).toList();
	}

	public static boolean bothAgreed(Meeting meeting) {
		return meeting.getRecordConsentMentorAt() != null && meeting.getRecordConsentMenteeAt() != null;
	}
}
