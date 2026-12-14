package com.dps.teknokent.util;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerSessionState;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.dto.responses.ProgramPeerSessionsResponse;

/** The program's peer sessions as a file: one row per session, times in Istanbul time. */
public final class PeerSessionsExport {

	private static final List<String> HEADERS = List.of(
			"Tarih", "Saat", "Süre (dk)", "Biçim", "Kategori", "Mentor", "Mentee", "Durum", "Puan");
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT);
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);

	private PeerSessionsExport() {
	}

	public static String filename(ProgramPeerSessionsResponse report, SessionsExport.Format format) {
		return "akran-gorusmeleri-" + report.from() + "-" + report.to()
				+ (format == SessionsExport.Format.CSV ? ".csv" : ".xlsx");
	}

	public static byte[] write(ProgramPeerSessionsResponse report, SessionsExport.Format format) {
		List<List<Object>> rows = new ArrayList<>();
		report.sessions().content().forEach(row -> rows.add(line(row)));
		return format == SessionsExport.Format.CSV
				? TableExport.csv(HEADERS, rows)
				: TableExport.xlsx("Akran görüşmeleri", HEADERS, rows);
	}

	private static List<Object> line(ProgramPeerSessionsResponse.Row row) {
		var start = row.scheduledAt().atZone(MeetingSlotTimes.APP_ZONE);
		return List.of(
				DAY.format(start),
				TIME.format(start),
				row.durationMinutes(),
				format(row.format()),
				category(row.category()),
				row.mentor() == null ? "" : row.mentor().name(),
				row.mentee().name(),
				state(row.state()),
				row.rating() == null ? "" : row.rating());
	}

	private static String format(@Nullable PeerMeetingFormat format) {
		if (format == null) {
			return "";
		}
		return switch (format) {
		case ONLINE -> "Çevrim içi";
		case IN_PERSON -> "Yüz yüze";
		};
	}

	private static String category(@Nullable PeerTopicCategory category) {
		return category == null ? "" : category.turkishLabel();
	}

	static String state(PeerSessionState state) {
		return switch (state) {
		case PLANNED -> "Planlı";
		case HELD -> "Yapıldı";
		case NO_SHOW -> "Gelmedi";
		case UNMARKED -> "İşaretlenmedi";
		case CANCELLED -> "İptal edildi";
		};
	}
}
