package com.dps.teknokent.util;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.jspecify.annotations.Nullable;

/** Writes a table as CSV or as a minimal XLSX, without a spreadsheet library. Shared by the report exports. */
public final class TableExport {

	private TableExport() {
	}

	/** CSV with a BOM, so Excel opens the Turkish letters as UTF-8. */
	public static byte[] csv(List<String> headers, List<List<Object>> rows) {
		StringBuilder out = new StringBuilder("﻿");
		appendCsvLine(out, headers);
		rows.forEach(row -> appendCsvLine(out, row));
		return out.toString().getBytes(StandardCharsets.UTF_8);
	}

	private static void appendCsvLine(StringBuilder out, List<?> cells) {
		for (int i = 0; i < cells.size(); i++) {
			if (i > 0) {
				out.append(',');
			}
			Object cell = cells.get(i);
			out.append(cell instanceof BigDecimal number ? number.toPlainString() : csvText(String.valueOf(cell)));
		}
		out.append("\r\n");
	}

	/** Quotes when needed, and keeps a name like "=1+1" from running as a formula when Excel opens the file. */
	private static String csvText(String value) {
		String safe = !value.isEmpty() && "=+-@\t\r".indexOf(value.charAt(0)) >= 0 ? "'" + value : value;
		if (safe.contains(",") || safe.contains("\"") || safe.contains("\n") || safe.contains("\r")) {
			return "\"" + safe.replace("\"", "\"\"") + "\"";
		}
		return safe;
	}

	/** One sheet of a workbook; {@code note} is a line above the column names, for what a reader must know first. */
	public record Sheet(String name, @Nullable String note, List<String> headers, List<List<Object>> rows) {
	}

	/** A one-sheet workbook; numbers stay numbers, everything else is inline text. */
	public static byte[] xlsx(String sheetName, List<String> headers, List<List<Object>> rows) {
		return xlsx(List.of(new Sheet(sheetName, null, headers, rows)));
	}

	/** A workbook of these sheets, in this order. */
	public static byte[] xlsx(List<Sheet> sheets) {
		StringBuilder types = new StringBuilder();
		StringBuilder names = new StringBuilder();
		StringBuilder links = new StringBuilder();
		for (int number = 1; number <= sheets.size(); number++) {
			types.append("<Override PartName=\"/xl/worksheets/sheet").append(number)
					.append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
			names.append("<sheet name=\"").append(xml(sheets.get(number - 1).name())).append("\" sheetId=\"")
					.append(number).append("\" r:id=\"rId").append(number).append("\"/>");
			links.append("<Relationship Id=\"rId").append(number)
					.append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
					.append(number).append(".xml\"/>");
		}

		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
			entry(zip, "[Content_Types].xml",
					"<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
							+ "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
							+ "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
							+ "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
							+ "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
							+ types + "</Types>");
			entry(zip, "_rels/.rels",
					"<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
							+ "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
							+ "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
							+ "</Relationships>");
			entry(zip, "xl/workbook.xml",
					"<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
							+ "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
							+ "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
							+ "<sheets>" + names + "</sheets></workbook>");
			entry(zip, "xl/_rels/workbook.xml.rels",
					"<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
							+ "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
							+ links + "</Relationships>");
			for (int number = 1; number <= sheets.size(); number++) {
				entry(zip, "xl/worksheets/sheet" + number + ".xml", worksheet(sheets.get(number - 1)));
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return bytes.toByteArray();
	}

	private static String worksheet(Sheet sheet) {
		StringBuilder out = new StringBuilder(
				"<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
						+ "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
		if (sheet.note() != null) {
			appendXlsxRow(out, List.of(sheet.note()));
		}
		appendXlsxRow(out, sheet.headers());
		sheet.rows().forEach(row -> appendXlsxRow(out, row));
		return out.append("</sheetData></worksheet>").toString();
	}

	private static void appendXlsxRow(StringBuilder sheet, List<?> cells) {
		sheet.append("<row>");
		for (Object cell : cells) {
			if (cell instanceof Number number) {
				String value = number instanceof BigDecimal decimal ? decimal.toPlainString() : number.toString();
				sheet.append("<c><v>").append(value).append("</v></c>");
			} else {
				sheet.append("<c t=\"inlineStr\"><is><t>").append(xml(String.valueOf(cell))).append("</t></is></c>");
			}
		}
		sheet.append("</row>");
	}

	private static String xml(String value) {
		StringBuilder out = new StringBuilder(value.length());
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			switch (c) {
			case '&' -> out.append("&amp;");
			case '<' -> out.append("&lt;");
			case '>' -> out.append("&gt;");
			case '"' -> out.append("&quot;");
			default -> {
				if (allowedInXml(c)) {
					out.append(c);
				}
			}
			}
		}
		return out.toString();
	}

	/** Excel does not open a file with a character XML forbids, and people type these texts. */
	private static boolean allowedInXml(char c) {
		return (c >= 0x20 && c < 0xFFFE) || c == '\t' || c == '\n' || c == '\r';
	}

	private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
		zip.putNextEntry(new ZipEntry(name));
		zip.write(content.getBytes(StandardCharsets.UTF_8));
		zip.closeEntry();
	}
}
