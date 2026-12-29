package com.dps.teknokent.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.IskurSummaryAccess;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Attendance;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Iskur;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Peer;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.People;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Period;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Rating;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Sessions;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.TeamHours;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.TeamTasks;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.Topic;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse.WeeklyLogs;
import com.dps.teknokent.util.ManagementSummaryExport.Format;

class ManagementSummaryExportTest {

	private static final UUID PROGRAM = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final LocalDate MADE = LocalDate.of(2026, 12, 25);

	@Test
	void theExcelFileHasOneNumberPerRowNextToThePeriodBefore() throws IOException {
		String sheet = sheet(summary(iskur(6000, team("Medya", 4))), AppLanguage.TR);

		assertThat(sheet)
				.contains(row("Yapılan görüşme", 12, 8))
				.contains(row("Görüşme saati", "9.5", "6"))
				.contains(row("Kariyer ve Staj – Görüşme", 12, 8))
				.contains(row("Ekip çalışması saati", 100, 80))
				.contains(row("Medya – Biten", 4, 3))
				.contains("1 Aralık 2026 – 25 Aralık 2026", "1 Kasım 2026 – 25 Kasım 2026")
				.contains("Hazırlanma tarihi: 25 Aralık 2026");
	}

	@Test
	void anUnknownNumberIsSaidToBeUnknownAndNotShownAsZero() throws IOException {
		String sheet = sheet(summary(null), AppLanguage.EN);

		assertThat(sheet).contains(row("Average rating", "No data", "4.25"));
		assertThat(sheet).contains(row("No-shows", 0, 0));
	}

	@Test
	void withoutAPeriodBeforeEveryRowSaysThereIsNoComparison() throws IOException {
		Period now = summary(iskur(60, team("Medya", 1))).period();

		String sheet = sheet(new ManagementSummaryResponse(now, null), AppLanguage.EN);

		assertThat(sheet)
				.contains(row("Sessions held", 12, "No comparison"))
				.contains(row("Medya – Done", 1, "No comparison"));
		assertThat(pdfText(new ManagementSummaryResponse(now, null), AppLanguage.EN))
				.contains("Compared with: No comparison");
	}

	@Test
	void aSemesterIsComparedWithTheOtherProgramByName() throws IOException {
		Period now = summary(null).period();
		Period fall = new Period(UUID.fromString("00000000-0000-0000-0000-0000000000a2"), "Güz Dönemi",
				LocalDate.of(2026, 2, 1), LocalDate.of(2026, 6, 30), LocalDate.of(2026, 6, 30), false, now.peer(),
				IskurSummaryAccess.NOT_IN_PROGRAM, null);

		assertThat(pdfText(new ManagementSummaryResponse(now, fall), AppLanguage.TR))
				.contains("Güz Dönemi, 1 Şubat 2026 – 30 Haziran 2026");
	}

	@Test
	void bothFilesSayWhenIskurNumbersAreLeftOut() throws IOException {
		Period now = summary(null).period();
		ManagementSummaryResponse partial = new ManagementSummaryResponse(new Period(PROGRAM, now.programName(),
				now.from(), now.to(), now.countedTo(), true, now.peer(), IskurSummaryAccess.NOT_AVAILABLE_TO_YOU,
				null), null);

		assertThat(sheet(partial, AppLanguage.EN)).contains("Not in this file");
		assertThat(pdfText(partial, AppLanguage.EN)).contains("can see the İŞKUR numbers")
				.doesNotContain("Team hours");
		assertThat(sheet(summary(null), AppLanguage.EN)).doesNotContain("Not in this file");
	}

	@Test
	void aPeriodThatHasNotBegunHasNoNumbers() throws IOException {
		Period future = new Period(PROGRAM, "Bahar", LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 28), null, false,
				null, IskurSummaryAccess.AVAILABLE, new Iskur(null, null, List.of()));
		ManagementSummaryResponse summary = new ManagementSummaryResponse(future, null);

		assertThat(sheet(summary, AppLanguage.EN))
				.contains(row("Sessions held", "No data", "No comparison"))
				.contains(row("Team hours", "No data", "No comparison"))
				.contains(row("Weekly logs sent", "No data", "No comparison"));
		assertThat(pdfText(summary, AppLanguage.EN)).contains("1 February 2027 – 28 February 2027");
	}

	@Test
	void thePdfIsOnePageWithTurkishLettersAndTurkishNumbers() throws IOException {
		String text = pdfText(summary(iskur(75000, team("Araştırma", 4))), AppLanguage.TR);

		assertThat(text).contains("Yönetim özeti", "Üniversite ve Kampüs Yaşamı", "İŞKUR", "9,5", "1.250",
				"Araştırma", "Veri yok");
	}

	@ParameterizedTest
	@EnumSource(AppLanguage.class)
	void thePdfCutsNoneOfItsOwnNames(AppLanguage language) throws IOException {
		assertThat(pdfText(summary(iskur(6000, team("Medya", 4))), language)).doesNotContain("…");
	}

	@Test
	void manyTeamsStillFitOnOnePageAndTheRestAreCounted() throws IOException {
		TeamTasks[] teams = IntStream.rangeClosed(1, 120).mapToObj(i -> team("Ekip " + i, i))
				.toArray(TeamTasks[]::new);

		String text = pdfText(summary(iskur(6000, teams)), AppLanguage.EN);

		assertThat(text).contains("Ekip 1 ").containsPattern("and \\d+ more teams").doesNotContain("Ekip 120");
		assertThat(sheet(summary(iskur(6000, teams)), AppLanguage.EN)).contains("Ekip 120 – Overdue");
	}

	@Test
	void aLongNameIsCutAndACharacterTheFontLacksDoesNotStopThePdf() throws IOException {
		String text = pdfText(summary(iskur(6000, team("Medya 🚀 " + "çok uzun ".repeat(20), 2))), AppLanguage.TR);

		assertThat(text).contains("Medya ?").contains("…");
	}

	@Test
	void theFileIsNamedInItsLanguageAfterThePeriod() {
		ManagementSummaryResponse summary = summary(null);

		assertThat(ManagementSummaryExport.filename(summary, AppLanguage.TR, Format.XLSX))
				.isEqualTo("yonetim-ozeti-2026-12-01-2026-12-31.xlsx");
		assertThat(ManagementSummaryExport.filename(summary, AppLanguage.EN, Format.PDF))
				.isEqualTo("management-summary-2026-12-01-2026-12-31.pdf");
	}

	private static ManagementSummaryResponse summary(@Nullable Iskur iskur) {
		Period before = new Period(PROGRAM, "Bahar Dönemi Akran Mentorluğu", LocalDate.of(2026, 11, 1),
				LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 25), false, peer(8, 360, 4.25), access(iskur),
				iskur == null ? null : earlier(iskur));
		return new ManagementSummaryResponse(new Period(PROGRAM, "Bahar Dönemi Akran Mentorluğu",
				LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 25), true,
				peer(12, 570, null), access(iskur), iskur), before);
	}

	private static IskurSummaryAccess access(@Nullable Iskur iskur) {
		return iskur == null ? IskurSummaryAccess.NOT_IN_PROGRAM : IskurSummaryAccess.AVAILABLE;
	}

	private static Peer peer(int held, int minutes, @Nullable Double average) {
		List<Topic> topics = new ArrayList<>();
		for (PeerTopicCategory category : PeerTopicCategory.values()) {
			boolean careers = category == PeerTopicCategory.CAREER_INTERNSHIP;
			topics.add(new Topic(category, careers ? held : 0, careers ? minutes : 0));
		}
		topics.add(new Topic(null, 0, 0));
		return new Peer(new People(140, 96, 18, 15, 3, 7), 41, new Sessions(held, minutes, 2, 0, 1, topics),
				new Rating(average, 3, held), new Attendance(80, 100, 80));
	}

	private static Iskur iskur(int minutes, TeamTasks... teams) {
		return new Iskur(new TeamHours(LocalDate.of(2026, 12, 20), minutes, 7200, 2), new WeeklyLogs(40, 36, 30),
				List.of(teams));
	}

	private static Iskur earlier(Iskur iskur) {
		return new Iskur(new TeamHours(LocalDate.of(2026, 11, 22), 4800, 7200, 2), new WeeklyLogs(38, 30, 30),
				iskur.tasks().stream().map(team -> team(team.team(), team.done() - 1)).toList());
	}

	private static TeamTasks team(String name, int done) {
		return new TeamTasks(name, done, 2, 1);
	}

	private static String row(String name, Object value, Object before) {
		return "<row>" + cell(name) + cell(value) + cell(before);
	}

	private static String cell(Object value) {
		return value instanceof Integer || value.toString().matches("[\\d.]+")
				? "<c><v>" + value + "</v></c>"
				: "<c t=\"inlineStr\"><is><t>" + value + "</t></is></c>";
	}

	private static String sheet(ManagementSummaryResponse summary, AppLanguage language) throws IOException {
		byte[] file = ManagementSummaryExport.write(summary, language, Format.XLSX, MADE);
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(file), StandardCharsets.UTF_8)) {
			for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				if (entry.getName().endsWith("sheet1.xml")) {
					return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
				}
			}
		}
		throw new AssertionError("no sheet in the file");
	}

	private static String pdfText(ManagementSummaryResponse summary, AppLanguage language) throws IOException {
		try (PDDocument document = Loader
				.loadPDF(ManagementSummaryExport.write(summary, language, Format.PDF, MADE))) {
			assertThat(document.getNumberOfPages()).isEqualTo(1);
			return new PDFTextStripper().getText(document);
		}
	}
}
