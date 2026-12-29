package com.dps.teknokent.util;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.dto.responses.ManagementSummaryResponse;
import com.dps.teknokent.util.ManagementSummaryLines.Line;
import com.dps.teknokent.util.ManagementSummaryLines.Row;
import com.dps.teknokent.util.ManagementSummaryLines.Table;

/** Yönetim özeti as a file to pass on: an Excel table with one number per row, or a one-page PDF. */
public final class ManagementSummaryExport {

	public enum Format {
		XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", ".xlsx"),
		PDF("application/pdf", ".pdf");

		private final String contentType;
		private final String extension;

		Format(String contentType, String extension) {
			this.contentType = contentType;
			this.extension = extension;
		}

		public String contentType() {
			return contentType;
		}
	}

	private ManagementSummaryExport() {
	}

	public static String filename(ManagementSummaryResponse summary, AppLanguage language, Format format) {
		return ManagementSummaryLines.text(language, "filename", summary.period().from().toString(),
				summary.period().to().toString()) + format.extension;
	}

	/** {@code madeOn} is printed in the file, so a reader knows how fresh a running period's numbers are. */
	public static byte[] write(ManagementSummaryResponse summary, AppLanguage language, Format format,
			LocalDate madeOn) {
		ManagementSummaryLines lines = ManagementSummaryLines.of(summary, language);
		String made = ManagementSummaryLines.text(language, "made", ManagementSummaryLines.day(madeOn, language));
		return switch (format) {
		case XLSX -> xlsx(lines, made, ManagementSummaryLines.hidesIskur(summary.period()));
		case PDF -> ManagementSummaryPdf.write(lines, made);
		};
	}

	private static byte[] xlsx(ManagementSummaryLines lines, String made, boolean hidesIskur) {
		AppLanguage language = lines.language();
		String noPrevious = ManagementSummaryLines.text(language, "noPrevious");
		boolean compared = lines.comparedWith() != null;
		List<List<Object>> rows = new ArrayList<>();
		rows.add(List.of(ManagementSummaryLines.text(language, "program"), lines.program(), "", made));
		rows.add(List.of(ManagementSummaryLines.text(language, "period"), lines.period(),
				lines.comparedWith() == null ? noPrevious : lines.comparedWith(), ""));
		lines.peer().forEach(line -> rows.add(row(line, language, compared)));
		addTable(rows, lines.topics(), language, compared);
		lines.iskur().forEach(line -> rows.add(row(line, language, compared)));
		if (lines.tasks() != null) {
			addTable(rows, lines.tasks(), language, compared);
		}
		if (hidesIskur) {
			rows.add(List.of(ManagementSummaryLines.text(language, "iskur"),
					ManagementSummaryLines.text(language, "hiddenValue"), "",
					ManagementSummaryLines.text(language, "hidden")));
		}
		return TableExport.xlsx(ManagementSummaryLines.text(language, "title"), List.of(
				ManagementSummaryLines.text(language, "number"), ManagementSummaryLines.text(language, "value"),
				ManagementSummaryLines.text(language, "before"), ManagementSummaryLines.text(language, "how")), rows);
	}

	private static List<Object> row(Line line, AppLanguage language, boolean compared) {
		return List.of(line.name(), shown(line.value(), language), before(line.before(), language, compared),
				line.how());
	}

	private static void addTable(List<List<Object>> rows, Table table, AppLanguage language, boolean compared) {
		for (Row row : table.rows()) {
			for (int i = 0; i < row.values().size(); i++) {
				rows.add(List.of(row.name() + " – " + table.columns().get(i + 1),
						shown(row.values().get(i), language), before(row.before().get(i), language, compared),
						table.how()));
			}
		}
	}

	private static Object before(@Nullable BigDecimal number, AppLanguage language, boolean compared) {
		return compared ? shown(number, language) : ManagementSummaryLines.text(language, "noPrevious");
	}

	private static Object shown(@Nullable BigDecimal number, AppLanguage language) {
		return number == null ? ManagementSummaryLines.text(language, "noData") : number;
	}
}
