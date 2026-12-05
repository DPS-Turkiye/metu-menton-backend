package com.dps.teknokent.service;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Whether a peer session may be recorded: the switch is on, the transcript bot runs and its provider is set up. Off
 * by default, so a deployment records nothing until all three are in place. Also how long a recording is kept, and
 * the hours the bot's host runs, since only a session inside them can have a bot.
 */
@Component
public class PeerRecordingSettings {

	static final int DEFAULT_RETENTION_DAYS = 90;
	static final String DEFAULT_DAYS = "MON-FRI";
	static final String DEFAULT_HOURS = "08:00-21:00";
	private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");

	private final boolean available;
	private final Duration retention;
	private final Set<DayOfWeek> days;
	private final LocalTime opens;
	private final LocalTime closes;

	public PeerRecordingSettings(
			@Value("${app.peer-recording.enabled:}") String enabled,
			@Value("${meeting.transcript-bot.enabled:false}") String botEnabled,
			MeetingProviderStatus provider,
			@Value("${app.peer-recording.retention-days:}") String retentionDays,
			@Value("${app.peer-recording.days:}") String days,
			@Value("${app.peer-recording.hours:}") String hours) {
		this.available = isOn(enabled) && isOn(botEnabled) && provider.isConfigured();
		this.retention = Duration.ofDays(retentionDays(retentionDays));
		this.days = days(days.isBlank() ? DEFAULT_DAYS : days);
		LocalTime[] window = hours(hours.isBlank() ? DEFAULT_HOURS : hours);
		this.opens = window[0];
		this.closes = window[1];
	}

	public boolean available() {
		return available;
	}

	/** A transcript and report are deleted this long after their session. */
	public Duration retention() {
		return retention;
	}

	/** Whether the whole session, from its start to its end, falls inside one day's bot hours (Istanbul time). */
	public boolean withinHours(Instant start, int durationMinutes) {
		ZonedDateTime from = start.atZone(ZONE);
		ZonedDateTime until = from.plusMinutes(durationMinutes);
		return days.contains(from.getDayOfWeek())
				&& until.toLocalDate().equals(from.toLocalDate())
				&& !from.toLocalTime().isBefore(opens)
				&& !until.toLocalTime().isAfter(closes);
	}

	// A declared but empty variable binds "" rather than the default, so blank means off here.
	private static boolean isOn(String value) {
		return Boolean.parseBoolean(value.trim().toLowerCase(Locale.ROOT));
	}

	private static int retentionDays(String value) {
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

	/** "MON-FRI", "SAT,SUN" or a mix such as "MON-WED,FRI". */
	private static Set<DayOfWeek> days(String value) {
		Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
		try {
			for (String part : value.split(",", -1)) {
				String[] range = part.trim().split("-", -1);
				if (range.length > 2) {
					throw new IllegalArgumentException(part);
				}
				DayOfWeek first = day(range[0]);
				DayOfWeek last = range.length == 2 ? day(range[1]) : first;
				for (DayOfWeek day = first;; day = day.plus(1)) {
					days.add(day);
					if (day == last) {
						break;
					}
				}
			}
		} catch (IllegalArgumentException invalid) {
			throw new IllegalStateException(
					"PEER_RECORDING_DAYS must list days such as MON-FRI or MON,WED, not '" + value.trim() + "'.",
					invalid);
		}
		return days;
	}

	private static DayOfWeek day(String abbreviation) {
		String wanted = abbreviation.trim().toUpperCase(Locale.ROOT);
		for (DayOfWeek day : DayOfWeek.values()) {
			if (wanted.length() == 3 && day.name().startsWith(wanted)) {
				return day;
			}
		}
		throw new IllegalArgumentException(abbreviation);
	}

	/** "08:00-21:00": opening and closing time, the first before the second. */
	private static LocalTime[] hours(String value) {
		String[] parts = value.trim().split("-", -1);
		try {
			if (parts.length == 2) {
				LocalTime opens = LocalTime.parse(parts[0].trim());
				LocalTime closes = LocalTime.parse(parts[1].trim());
				if (opens.isBefore(closes)) {
					return new LocalTime[] { opens, closes };
				}
			}
		} catch (DateTimeParseException ignored) {
			// Reported below with the value.
		}
		throw new IllegalStateException(
				"PEER_RECORDING_HOURS must be an opening and a closing time such as 08:00-21:00, not '"
						+ value.trim() + "'.");
	}
}
