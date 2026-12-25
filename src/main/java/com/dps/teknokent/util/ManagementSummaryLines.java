package com.dps.teknokent.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.IskurSummaryAccess;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Iskur;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Peer;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Period;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.TeamHours;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.TeamTasks;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Topic;

/**
 * A management summary as named lines in one language. The Excel file and the PDF are both written from these, so they
 * cannot show different numbers.
 */
record ManagementSummaryLines(
		AppLanguage language,
		String program,
		String period,
		@Nullable String comparedWith,
		List<Line> peer,
		List<Line> iskur,
		Table topics,
		@Nullable Table tasks,
		List<String> notes) {

	private static final String KEYS = "managementSummary.";

	/** One number, and the same one of the period before; null when it was not known. */
	record Line(String name, @Nullable BigDecimal value, @Nullable BigDecimal before, String how) {
	}

	/** Several numbers about each of a list of things. {@code columns} names the things first, then each number. */
	record Table(String title, List<String> columns, List<Row> rows, String how) {
	}

	record Row(String name, List<@Nullable BigDecimal> values, List<@Nullable BigDecimal> before) {
	}

	static ManagementSummaryLines of(ManagementSummaryResponse summary, AppLanguage language) {
		Period now = summary.period();
		Period before = summary.previous();
		Reader reader = new Reader(language, now, before);
		return new ManagementSummaryLines(language, now.programName(), days(now, language),
				before == null ? null : comparedWith(now, before, language), reader.peer(), reader.iskur(),
				reader.topics(), reader.tasks(), notes(now, language));
	}

	static String text(AppLanguage language, String key, @Nullable Object... args) {
		return Texts.get(language, KEYS + key, args);
	}

	/** Whether the program has İŞKUR numbers this reader may not have, so the file must say they are missing. */
	static boolean hidesIskur(Period period) {
		return period.iskurAccess() == IskurSummaryAccess.NOT_AVAILABLE_TO_YOU;
	}

	static String day(LocalDate day, AppLanguage language) {
		return DateTimeFormatter.ofPattern("d MMMM yyyy", language.locale()).format(day);
	}

	static BigDecimal hours(int minutes) {
		return BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP)
				.stripTrailingZeros();
	}

	private static String days(Period period, AppLanguage language) {
		LocalDate last = period.countedTo() == null ? period.to() : period.countedTo();
		return day(period.from(), language) + " – " + day(last, language);
	}

	private static String comparedWith(Period now, Period before, AppLanguage language) {
		String days = days(before, language);
		return before.programId().equals(now.programId()) ? days : before.programName() + ", " + days;
	}

	private static List<String> notes(Period now, AppLanguage language) {
		List<String> notes = new ArrayList<>();
		notes.add(text(language, "note.held"));
		notes.add(text(language, "note.noData"));
		notes.add(text(language, "note.comparison"));
		Iskur iskur = now.iskur();
		if (iskur != null) {
			notes.add(text(language, "how.teamHours"));
			if (iskur.hours() != null) {
				notes.add(text(language, "until", day(iskur.hours().countedTo(), language)));
			}
			notes.add(text(language, "taskHow"));
		}
		if (hidesIskur(now)) {
			notes.add(text(language, "hidden"));
		}
		return notes;
	}

	/** Reads the same number from both periods. */
	private record Reader(AppLanguage language, Period now, @Nullable Period before) {

		List<Line> peer() {
			return List.of(
					peer("enrolledStudents", peer -> count(peer.people().enrolledStudents())),
					peer("activeStudents", peer -> count(peer.people().activeStudents())),
					peer("peerMentors", peer -> count(peer.people().peerMentors())),
					peer("mentorsWithSession", peer -> count(peer.people().mentorsWithSession())),
					peer("activeMatches", peer -> count(peer.activeMatches())),
					peer("sessionsHeld", peer -> count(peer.sessions().held())),
					peer("sessionHours", peer -> hours(peer.sessions().heldMinutes())),
					peer("rating", peer -> decimal(peer.rating().average())),
					peer("ratedSessions", peer -> count(peer.rating().ratedSessions())),
					peer("cancelled", peer -> count(peer.sessions().cancelled())),
					peer("noShow", peer -> count(peer.sessions().noShow())),
					peer("notMarked", peer -> count(peer.sessions().notMarked())),
					peer("attendance", peer -> count(peer.attendance().rate())),
					peer("checkIns", peer -> count(peer.attendance().checkIns())),
					peer("expectedCheckIns", peer -> count(peer.attendance().expected())),
					peer("newPeerMentors", peer -> count(peer.people().newPeerMentors())),
					peer("badges", peer -> count(peer.people().badgesEarned())));
		}

		List<Line> iskur() {
			if (now.iskur() == null) {
				return List.of();
			}
			return List.of(
					teamHours("teamHours", hours -> hours(hours.minutes())),
					teamHours("teamTarget", hours -> hours(hours.targetMinutes())),
					teamHours("withoutWorkDays", hours -> count(hours.studentsWithoutWorkDays())),
					iskur("weeklyLogs", iskur -> iskur.logs() == null ? null : count(iskur.logs().sent())),
					iskur("expectedLogs", iskur -> iskur.logs() == null ? null : count(iskur.logs().expected())),
					iskur("approvedLogs", iskur -> iskur.logs() == null ? null : count(iskur.logs().approved())));
		}

		Table topics() {
			List<Topic> topics = now.peer() == null ? List.of() : now.peer().sessions().topics();
			Map<String, Topic> earlier = new HashMap<>();
			if (before != null && before.peer() != null) {
				before.peer().sessions().topics().forEach(topic -> earlier.put(nameOf(topic), topic));
			}
			List<Row> rows = topics.stream()
					.map(topic -> new Row(nameOf(topic), numbersOf(topic), numbersOf(earlier.get(nameOf(topic)))))
					.toList();
			return new Table(text("topics"), List.of(text("topic"), text("sessions"), text("hours")), rows,
					text("topicHow"));
		}

		@Nullable
		Table tasks() {
			if (now.iskur() == null) {
				return null;
			}
			Map<String, TeamTasks> earlier = new HashMap<>();
			if (before != null && before.iskur() != null) {
				before.iskur().tasks().forEach(team -> earlier.put(team.team(), team));
			}
			List<Row> rows = now.iskur().tasks().stream()
					.map(team -> new Row(team.team(), numbersOf(team), numbersOf(earlier.get(team.team()))))
					.toList();
			return new Table(text("tasks"), List.of(text("team"), text("done"), text("open"), text("overdue")), rows,
					text("taskHow"));
		}

		private String nameOf(Topic topic) {
			PeerTopicCategory category = topic.category();
			return category == null ? text("noTopic") : Texts.get(language, "peerTopic." + category.name());
		}

		private static List<@Nullable BigDecimal> numbersOf(@Nullable Topic topic) {
			return topic == null
					? Arrays.asList(null, null)
					: Arrays.asList(count(topic.sessions()), hours(topic.minutes()));
		}

		private static List<@Nullable BigDecimal> numbersOf(@Nullable TeamTasks team) {
			return team == null
					? Arrays.asList(null, null, null)
					: Arrays.asList(count(team.done()), count(team.open()), count(team.overdue()));
		}

		private String text(String key) {
			return ManagementSummaryLines.text(language, key);
		}

		private Line peer(String key, Function<Peer, @Nullable BigDecimal> number) {
			return line(key, period -> period.peer() == null ? null : number.apply(period.peer()));
		}

		private Line iskur(String key, Function<Iskur, @Nullable BigDecimal> number) {
			return line(key, period -> period.iskur() == null ? null : number.apply(period.iskur()));
		}

		private Line teamHours(String key, Function<TeamHours, @Nullable BigDecimal> number) {
			return iskur(key, iskur -> iskur.hours() == null ? null : number.apply(iskur.hours()));
		}

		private Line line(String key, Function<Period, @Nullable BigDecimal> number) {
			return new Line(text("number." + key), number.apply(now), before == null ? null : number.apply(before),
					text("how." + key));
		}

		private static @Nullable BigDecimal count(@Nullable Integer number) {
			return number == null ? null : BigDecimal.valueOf(number);
		}

		private static @Nullable BigDecimal decimal(@Nullable Double number) {
			return number == null ? null : BigDecimal.valueOf(number).stripTrailingZeros();
		}

		private static @Nullable BigDecimal hours(@Nullable Integer minutes) {
			return minutes == null ? null : ManagementSummaryLines.hours(minutes.intValue());
		}
	}
}
