package com.dps.teknokent.service;

import com.dps.teknokent.repository.MeetingRepository;

/** Consent gates for tests: Teknokent's lets everything through; ODTÜ's with recording on and the default hours. */
final class TestRecordingGates {

	static final PeerRecordingSettings RECORDING_ON = new PeerRecordingSettings("true", "true",
			new MeetingProviderStatus("https://vexa.test", "key"), "", "", "");

	private TestRecordingGates() {
	}

	static RecordingConsentGate teknokent(MeetingRepository meetingRepository) {
		return new RecordingConsentGate(new EditionService("TEKNOKENT"), meetingRepository, RECORDING_ON);
	}

	static RecordingConsentGate odtu(MeetingRepository meetingRepository, PeerRecordingSettings settings) {
		return new RecordingConsentGate(new EditionService("ODTU"), meetingRepository, settings);
	}
}
