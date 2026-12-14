package com.dps.teknokent.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.ProgramParticipantRole;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.MentorLoad;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.MentoringActivity;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.ParticipantRow;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.RequestCounts;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.SessionCounts;
import com.dps.teknokent.dto.responses.ProgramStatisticsResponse.Summary;

class ProgramStatisticsExportTest {

	private final ProgramStatisticsResponse report = new ProgramStatisticsResponse(
			UUID.randomUUID(),
			new Summary(2, 1, 1, 3, 1, 1, 1, 0, 1, 2, 1, 90),
			List.of(
					new ParticipantRow(
							UUID.randomUUID(),
							"Mentor Beta",
							"mentor@example.invalid",
							"Bilgisayar Mühendisliği",
							ProgramParticipantRole.PEER_MENTOR,
							new RequestCounts(0, 0, 0, 0, 0),
							new SessionCounts(1, 2, 1, 90),
							new MentoringActivity(1, 3),
							Instant.parse("2026-12-09T11:30:00Z"),
							new MentorLoad(2, 5, 1, true)),
					new ParticipantRow(
							UUID.randomUUID(),
							"=HYPERLINK(\"http://bad.invalid\")",
							"student@example.invalid",
							null,
							ProgramParticipantRole.STUDENT,
							new RequestCounts(3, 1, 1, 1, 2),
							new SessionCounts(0, 0, 0, 0),
							new MentoringActivity(0, 0),
							null,
							null),
					new ParticipantRow(
							UUID.randomUUID(),
							"Mentor Uncapped",
							"uncapped@example.invalid",
							null,
							ProgramParticipantRole.PEER_MENTOR,
							new RequestCounts(0, 0, 0, 0, 0),
							new SessionCounts(0, 0, 0, 0),
							new MentoringActivity(0, 0),
							null,
							new MentorLoad(1, null, 0, true))));

	@Test
	void csvHasBomIstanbulTimestampFormulaEscapingAndRoleLabels() {
		String csv = new String(ProgramStatisticsExport.write(report, SessionsExport.Format.CSV),
				StandardCharsets.UTF_8);

		assertThat(csv).startsWith("\uFEFFAd Soyad,E-posta,Bölüm,Rol,Gönderilen talep,Kabul edilen,Reddedilen,"
				+ "Açık talep,Koordinatör eşleştirmesi,Planlanan görüşme,Gerçekleşen görüşme,İptal edilen görüşme,Toplam dakika,"
				+ "Son görüşme,Mentorluk aldığı görüşme,Mentorluk verdiği görüşme,Aktif mentee,Kapasite,Bekleyen gelen talep\r\n");
		// 2026-12-09T11:30:00Z is 14:30 in Europe/Istanbul (UTC+3).
		assertThat(csv).contains(
				"Mentor Beta,mentor@example.invalid,Bilgisayar Mühendisliği,Akran Mentoru,0,0,0,0,0,1,2,1,90,"
						+ "09.12.2026 14:30,1,3,2,5,1\r\n");
		assertThat(csv).contains(
				"\"'=HYPERLINK(\"\"http://bad.invalid\"\")\",student@example.invalid,,Öğrenci,3,1,1,1,2,0,0,0,0,,0,0,,,\r\n");
		assertThat(csv).contains(
				"Mentor Uncapped,uncapped@example.invalid,,Akran Mentoru,0,0,0,0,0,0,0,0,0,,0,0,1,,0\r\n");
		assertThat(ProgramStatisticsExport.filename(LocalDate.of(2026, 12, 11), SessionsExport.Format.CSV))
				.isEqualTo("istatistikler-2026-12-11.csv");
	}

	@Test
	void xlsxKeepsNumbersNumericAndEscapesFormulasAsInlineStrings() throws IOException {
		Map<String, String> parts = unzip(ProgramStatisticsExport.write(report, SessionsExport.Format.XLSX));

		assertThat(parts).containsKeys("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml",
				"xl/_rels/workbook.xml.rels", "xl/worksheets/sheet1.xml");
		String sheet = parts.get("xl/worksheets/sheet1.xml");
		assertThat(sheet).contains("<t>Mentor Beta</t>", "<t>09.12.2026 14:30</t>",
				"<c><v>90</v></c>", "<c><v>2</v></c><c><v>5</v></c><c><v>1</v></c>");
		assertThat(sheet).contains("<t>=HYPERLINK(&quot;http://bad.invalid&quot;)</t>")
				.doesNotContain("<f>");
		assertThat(ProgramStatisticsExport.filename(LocalDate.of(2026, 12, 11), SessionsExport.Format.XLSX))
				.isEqualTo("istatistikler-2026-12-11.xlsx");
	}

	private static Map<String, String> unzip(byte[] bytes) throws IOException {
		Map<String, String> parts = new HashMap<>();
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
			for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				parts.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
			}
		}
		return parts;
	}
}
