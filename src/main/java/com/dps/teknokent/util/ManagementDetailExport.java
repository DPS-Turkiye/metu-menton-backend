package com.dps.teknokent.util;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.dto.responses.ManagementDetailResponse;
import com.dps.teknokent.dto.responses.ManagementDetailResponse.MentorTopic;
import com.dps.teknokent.dto.responses.ManagementDetailResponse.Task;

/** Detay listesi as an Excel file with people's names: a sheet of mentors' sessions and one of students' tasks. */
public final class ManagementDetailExport {

	public static final String CONTENT_TYPE = ManagementSummaryExport.Format.XLSX.contentType();
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT);

	private ManagementDetailExport() {
	}

	public static String filename(ManagementDetailResponse detail, AppLanguage language) {
		return text(language, "filename", detail.from().toString(), detail.to().toString()) + ".xlsx";
	}

	public static byte[] write(ManagementDetailResponse detail, AppLanguage language) {
		List<TableExport.Sheet> sheets = new ArrayList<>();
		sheets.add(new TableExport.Sheet(text(language, "mentorships"), null,
				headers(language, "mentor", "topic", "sessions", "minutes", "hours"),
				detail.mentorships().stream().map(row -> line(row, language)).toList()));
		if (detail.tasks() != null) {
			sheets.add(new TableExport.Sheet(text(language, "tasks"),
					detail.tasks().everyTeam() ? null : text(language, "someTeams"),
					headers(language, "student", "team", "title", "kind", "dueDate", "state", "completedOn", "hours"),
					detail.tasks().rows().stream().map(row -> line(row, language)).toList()));
		}
		return TableExport.xlsx(sheets);
	}

	private static List<String> headers(AppLanguage language, String... columns) {
		List<String> headers = new ArrayList<>();
		for (String column : columns) {
			headers.add(text(language, "column." + column));
		}
		return headers;
	}

	/** Hours are rounded row by row; the minutes are there because they add up to the summary's total exactly. */
	private static List<Object> line(MentorTopic row, AppLanguage language) {
		PeerTopicCategory category = row.category();
		String topic = category == null
				? Texts.get(language, "managementSummary.noTopic")
				: Texts.get(language, "peerTopic." + category.name());
		return List.of(orEmpty(row.mentor()), topic, row.sessions(), row.minutes(),
				ManagementSummaryLines.hours(row.minutes()));
	}

	private static List<Object> line(Task row, AppLanguage language) {
		return List.of(orEmpty(row.student()), row.team(), row.title(), text(language, "kind." + row.kind().name()),
				DAY.format(row.dueDate()), text(language, "state." + row.state().name()),
				row.completedOn() == null ? "" : DAY.format(row.completedOn()),
				row.minutes() == null ? "" : ManagementSummaryLines.hours(row.minutes()));
	}

	private static String orEmpty(@Nullable String name) {
		return name == null ? "" : name;
	}

	private static String text(AppLanguage language, String key, Object... args) {
		return Texts.get(language, "managementDetail." + key, args);
	}
}
