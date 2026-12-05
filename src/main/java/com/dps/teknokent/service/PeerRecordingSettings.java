package com.dps.teknokent.service;

import java.time.Duration;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Whether a peer session may be recorded: the switch is on, the transcript bot runs and its provider is set up. Off
 * by default, so a deployment records nothing until all three are in place. Also how long a recording is kept.
 */
@Component
public class PeerRecordingSettings {

	static final int DEFAULT_RETENTION_DAYS = 90;

	private final boolean available;
	private final Duration retention;

	public PeerRecordingSettings(
			@Value("${app.peer-recording.enabled:}") String enabled,
			@Value("${meeting.transcript-bot.enabled:true}") String botEnabled,
			MeetingProviderStatus provider,
			@Value("${app.peer-recording.retention-days:}") String retentionDays) {
		this.available = isOn(enabled, false) && isOn(botEnabled, true) && provider.isConfigured();
		this.retention = Duration.ofDays(days(retentionDays));
	}

	public boolean available() {
		return available;
	}

	/** A transcript and report are deleted this long after their session. */
	public Duration retention() {
		return retention;
	}

	// A declared but empty variable binds "" rather than the default, so blank means the default here.
	private static boolean isOn(String value, boolean blank) {
		return value.isBlank() ? blank : Boolean.parseBoolean(value.trim().toLowerCase(Locale.ROOT));
	}

	private static int days(String value) {
		if (value.isBlank()) {
			return DEFAULT_RETENTION_DAYS;
		}
		try {
			int days = Integer.parseInt(value.trim());
			if (days > 0) {
				return days;
			}
		} catch (NumberFormatException ignored) {
			// Reported below with the value.
		}
		throw new IllegalStateException(
				"PEER_RECORDING_RETENTION_DAYS must be a whole number of days above 0, not '" + value.trim() + "'.");
	}
}
