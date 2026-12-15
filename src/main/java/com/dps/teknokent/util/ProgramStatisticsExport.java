package com.dps.teknokent.util;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.ProgramParticipantRole;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.MentorLoad;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.ParticipantRow;

/** Program participant statistics as CSV or XLSX, sharing {@link TableExport} formula safety and Istanbul times. */
public final class ProgramStatisticsExport {

	private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
			.withZone(MeetingSlotTimes.APP_ZONE);

	private static final List<String> HEADERS = List.of(
			"Ad Soyad",
			"E-posta",
			"Bölüm",
			"Rol",
			"Gönderilen talep",
			"Kabul edilen",
			"Reddedilen",
			"Açık talep",
			"Koordinatör eşleştirmesi",
			"Planlanan görüşme",
			"Gerçekleşen görüşme",
			"İptal edilen görüşme",
			"Toplam dakika",
			"Son görüşme",
			"Mentorluk aldığı görüşme",
			"Mentorluk verdiği görüşme",
			"Aktif mentee",
			"Kapasite",
			"Bekleyen gelen talep");

	private ProgramStatisticsExport() {
	}

	public static String filename(LocalDate today, SessionsExport.Format format) {
		return "istatistikler-" + today + (format == SessionsExport.Format.CSV ? ".csv" : ".xlsx");
	}

	public static byte[] write(ProgramStatisticsResponse report, SessionsExport.Format format) {
		List<List<Object>> rows = new ArrayList<>(report.participants().size());
		for (ParticipantRow person : report.participants()) {
			MentorLoad load = person.mentorLoad();
			rows.add(List.of(
					text(person.fullName()),
					text(person.email()),
					text(person.department()),
					roleLabel(person.role()),
					person.requests().sent(),
					person.requests().accepted(),
					person.requests().declined(),
					person.requests().open(),
					person.requests().handMatched(),
					person.sessions().scheduled(),
					person.sessions().held(),
					person.sessions().cancelled(),
					person.sessions().minutes(),
					formatInstant(person.lastSessionAt()),
					person.mentoring().sessionsTaken(),
					person.mentoring().sessionsGiven(),
					load == null ? "" : load.activeMentees(),
					load == null || load.menteeCapacity() == null ? "" : load.menteeCapacity(),
					load == null ? "" : load.openIncomingRequests()));
		}
		return format == SessionsExport.Format.CSV
				? TableExport.csv(HEADERS, rows)
				: TableExport.xlsx("İstatistikler", HEADERS, rows);
	}

	private static String roleLabel(ProgramParticipantRole role) {
		return role == ProgramParticipantRole.PEER_MENTOR ? "Akran Mentoru" : "Öğrenci";
	}

	private static String formatInstant(@Nullable Instant at) {
		return at == null ? "" : DATE_TIME.format(at);
	}

	private static String text(@Nullable String value) {
		return value == null ? "" : value;
	}
}
