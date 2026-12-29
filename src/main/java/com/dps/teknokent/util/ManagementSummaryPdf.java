package com.dps.teknokent.util;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.jspecify.annotations.Nullable;

import com.dps.teknokent.util.ManagementSummaryLines.Line;
import com.dps.teknokent.util.ManagementSummaryLines.Row;
import com.dps.teknokent.util.ManagementSummaryLines.Table;

/**
 * The management summary on one A4 page: the numbers on the left, topics and teams on the right, notes at the foot.
 * It always stays one page: the right side's rows shrink to fit many teams, and past that the page says how many
 * more there are.
 */
final class ManagementSummaryPdf {

	// The PDF's built-in fonts have no ğ, ş, ı or İ. PDFBox carries this one (SIL Open Font License, which allows
	// embedding) as its own fallback.
	private static final String FONT = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

	private static final float MARGIN = 40;
	private static final float RIGHT_EDGE = PDRectangle.A4.getWidth() - MARGIN;
	private static final float TOP = PDRectangle.A4.getHeight() - MARGIN;
	private static final float LEFT_END = 300;
	private static final float RIGHT_START = 320;
	private static final float ROW = 15;
	private static final float SMALLEST_ROW = 10.5f;
	private static final float TEXT_PER_ROW = 0.58f;
	private static final float NOTE_SIZE = 7.5f;
	private static final float NOTE_ROW = 10;
	private static final float GAP = 6;
	private static final float NUMBER_WIDTH = 62;
	private static final float TOPIC_NUMBER_WIDTH = 44;
	private static final float TEAM_NUMBER_WIDTH = 40;

	private static final float INK = 0.13f;
	private static final float MUTED = 0.42f;
	private static final float RULE = 0.86f;

	private final ManagementSummaryLines lines;
	private final PDPageContentStream page;
	private final PDFont font;
	private final NumberFormat numbers;

	private ManagementSummaryPdf(ManagementSummaryLines lines, PDPageContentStream page, PDFont font) {
		this.lines = lines;
		this.page = page;
		this.font = font;
		this.numbers = NumberFormat.getNumberInstance(lines.language().locale());
		this.numbers.setMaximumFractionDigits(2);
	}

	static byte[] write(ManagementSummaryLines lines, String made) {
		try (PDDocument document = new PDDocument();
				InputStream fontFile = Objects.requireNonNull(PDFont.class.getResourceAsStream(FONT), FONT)) {
			PDPage page = new PDPage(PDRectangle.A4);
			document.addPage(page);
			document.getDocumentInformation().setTitle(ManagementSummaryLines.text(lines.language(), "title"));
			document.getDocumentCatalog().setLanguage(lines.language().code());
			PDFont font = PDType0Font.load(document, fontFile);
			try (PDPageContentStream content = new PDPageContentStream(document, page)) {
				new ManagementSummaryPdf(lines, content, font).draw(made);
			}
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			document.save(bytes);
			return bytes.toByteArray();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private void draw(String made) throws IOException {
		float bodyTop = header(made) - 2 * GAP;
		float bodyEnd = notes() + 2 * GAP;
		numbers(bodyTop);
		tables(bodyTop, bodyEnd);
	}

	private float header(String made) throws IOException {
		float y = TOP - 14;
		left(text("title"), MARGIN, y, 18, INK, RIGHT_EDGE - MARGIN);
		y -= 20;
		left(lines.program(), MARGIN, y, 12, INK, RIGHT_EDGE - MARGIN);
		y -= 16;
		left(text("period") + ": " + lines.period(), MARGIN, y, 9, MUTED, RIGHT_EDGE - MARGIN);
		y -= 12;
		String before = lines.comparedWith() == null ? text("noPrevious") : lines.comparedWith();
		left(text("comparedWith") + ": " + before, MARGIN, y, 9, MUTED, RIGHT_EDGE - MARGIN);
		y -= 12;
		left(made, MARGIN, y, 9, MUTED, RIGHT_EDGE - MARGIN);
		return y;
	}

	/** Draws the notes up from the foot of the page and returns where they start. */
	private float notes() throws IOException {
		List<String> wrapped = new ArrayList<>();
		for (String note : lines.notes()) {
			wrapped.addAll(wrap(note, NOTE_SIZE, RIGHT_EDGE - MARGIN));
		}
		float start = MARGIN + wrapped.size() * NOTE_ROW;
		float y = start - NOTE_ROW;
		for (String line : wrapped) {
			left(line, MARGIN, y, NOTE_SIZE, MUTED, RIGHT_EDGE - MARGIN);
			y -= NOTE_ROW;
		}
		rule(MARGIN, RIGHT_EDGE, start + GAP / 2);
		return start;
	}

	private void numbers(float top) throws IOException {
		List<String> columns = List.of(text("value"), text("before"));
		float y = heading(text("peer"), columns, MARGIN, LEFT_END, NUMBER_WIDTH, top, ROW);
		for (Line line : lines.peer()) {
			y = line(line, y);
		}
		if (!lines.iskur().isEmpty()) {
			y = heading(text("iskur"), columns, MARGIN, LEFT_END, NUMBER_WIDTH, y - GAP, ROW);
			for (Line line : lines.iskur()) {
				y = line(line, y);
			}
		}
	}

	private float line(Line line, float y) throws IOException {
		String before = lines.comparedWith() == null ? "–" : shown(line.before());
		return row(line.name(), List.of(shown(line.value()), before), MARGIN, LEFT_END, NUMBER_WIDTH, y, ROW);
	}

	private void tables(float top, float end) throws IOException {
		List<Row> teams = lines.tasks() == null ? List.of() : lines.tasks().rows();
		// Two headings, and the gap between the tables counted as a row.
		int rows = lines.topics().rows().size() + teams.size() + 3;
		float height = Math.clamp((top - end) / rows, SMALLEST_ROW, ROW);
		float y = table(lines.topics(), lines.topics().rows(), TOPIC_NUMBER_WIDTH, top, height);
		if (lines.tasks() == null) {
			return;
		}
		int room = (int) ((y - height - end) / height) - 1;
		boolean all = teams.size() <= room;
		List<Row> drawn = all ? teams : teams.subList(0, Math.max(0, room - 1));
		y = table(lines.tasks(), drawn, TEAM_NUMBER_WIDTH, y - height, height);
		if (!all) {
			String more = ManagementSummaryLines.text(lines.language(), "moreTeams", teams.size() - drawn.size());
			left(more, RIGHT_START, y - height * 0.7f, height * TEXT_PER_ROW, MUTED, RIGHT_EDGE - RIGHT_START);
		}
	}

	private float table(Table table, List<Row> rows, float numberWidth, float top, float height) throws IOException {
		List<String> columns = table.columns().subList(1, table.columns().size());
		float y = heading(table.title(), columns, RIGHT_START, RIGHT_EDGE, numberWidth, top, height);
		for (Row row : rows) {
			y = row(row.name(), row.values().stream().map(this::shown).toList(), RIGHT_START, RIGHT_EDGE, numberWidth,
					y, height);
		}
		return y;
	}

	private float heading(String title, List<String> columns, float from, float to, float numberWidth, float top,
			float height) throws IOException {
		cells(title, columns, from, to, numberWidth, top, height, INK, MUTED);
		return top - height;
	}

	private float row(String name, List<String> values, float from, float to, float numberWidth, float top,
			float height) throws IOException {
		rule(from, to, top);
		cells(name, values, from, to, numberWidth, top, height, MUTED, INK);
		return top - height;
	}

	private void cells(String name, List<String> values, float from, float to, float numberWidth, float top,
			float height, float nameColor, float valueColor) throws IOException {
		float size = height * TEXT_PER_ROW;
		float baseline = top - height * 0.7f;
		left(name, from, baseline, size, nameColor, to - from - values.size() * numberWidth - GAP);
		float end = to - (values.size() - 1) * numberWidth;
		for (String value : values) {
			String fitted = fit(value, size, numberWidth - 2);
			draw(fitted, end - width(fitted, size), baseline, size, valueColor);
			end += numberWidth;
		}
	}

	private String shown(@Nullable BigDecimal number) {
		return number == null ? text("noData") : numbers.format(number);
	}

	private String text(String key) {
		return ManagementSummaryLines.text(lines.language(), key);
	}

	private void left(String text, float x, float y, float size, float color, float room) throws IOException {
		draw(fit(text, size, room), x, y, size, color);
	}

	private void draw(String text, float x, float y, float size, float color) throws IOException {
		page.beginText();
		page.setNonStrokingColor(color);
		page.setFont(font, size);
		page.newLineAtOffset(x, y);
		page.showText(text);
		page.endText();
	}

	private void rule(float from, float to, float y) throws IOException {
		page.setStrokingColor(RULE);
		page.setLineWidth(0.5f);
		page.moveTo(from, y);
		page.lineTo(to, y);
		page.stroke();
	}

	private float width(String text, float size) throws IOException {
		return font.getStringWidth(text) / 1000 * size;
	}

	/** The text cut to the room there is, ending in "…"; program and team names are written by people. */
	private String fit(String text, float size, float room) throws IOException {
		String fitted = printable(text);
		if (width(fitted, size) <= room) {
			return fitted;
		}
		int end = fitted.length();
		while (end > 0 && width(fitted.substring(0, end) + "…", size) > room) {
			end--;
		}
		return fitted.substring(0, end) + "…";
	}

	private List<String> wrap(String text, float size, float room) throws IOException {
		List<String> wrapped = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : printable(text).split(" ", -1)) {
			String longer = line.isEmpty() ? word : line + " " + word;
			if (!line.isEmpty() && width(longer, size) > room) {
				wrapped.add(line.toString());
				line.setLength(0);
				line.append(word);
			} else {
				line.setLength(0);
				line.append(longer);
			}
		}
		wrapped.add(line.toString());
		return wrapped;
	}

	/** Drawing a character the font lacks (an emoji in a team's name) throws, so it becomes "?". */
	private String printable(String text) throws IOException {
		StringBuilder out = new StringBuilder();
		for (int codePoint : text.codePoints().toArray()) {
			String character = Character.toString(codePoint);
			out.append(Character.isWhitespace(codePoint) ? " " : inFont(character) ? character : "?");
		}
		return out.toString();
	}

	private boolean inFont(String character) throws IOException {
		try {
			font.encode(character);
			return true;
		} catch (IllegalArgumentException missing) {
			return false;
		}
	}
}
