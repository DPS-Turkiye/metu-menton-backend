package com.dps.teknokent.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.IskurTaskKind;
import com.dps.teknokent.domain.IskurTaskState;
import com.dps.teknokent.dto.responses.ManagementDetailResponse;
import com.dps.teknokent.dto.responses.ManagementDetailResponse.MentorTopic;
import com.dps.teknokent.dto.responses.ManagementDetailResponse.Task;
import com.dps.teknokent.dto.responses.ManagementDetailResponse.Tasks;

class ManagementDetailExportTest {

	private static final LocalDate FROM = LocalDate.of(2026, 12, 1);
	private static final LocalDate TO = LocalDate.of(2026, 12, 31);

	@Test
	void aSessionWithoutATopicOrAKnownMentorStillHasItsRow() throws IOException {
		String file = text(new ManagementDetailResponse(FROM, TO, List.of(new MentorTopic(null, null, 2, 50)), null),
				AppLanguage.EN);

		assertThat(file).contains("<t></t>", "<t>No topic</t>", "<v>2</v>", "<v>50</v>", "<v>0.83</v>")
				.contains("name=\"Mentoring\"")
				.doesNotContain("name=\"Tasks\"");
	}

	@Test
	void theTaskSheetIsTheSecondAndSaysFirstWhenTeamsAreMissing() throws IOException {
		Task task = new Task("Ayşe Yıldız", "Medya", "Afiş <1>", IskurTaskKind.EVENT, FROM, IskurTaskState.OPEN, null,
				null);

		String some = text(new ManagementDetailResponse(FROM, TO, List.of(), new Tasks(false, List.of(task))),
				AppLanguage.EN);
		String all = text(new ManagementDetailResponse(FROM, TO, List.of(), new Tasks(true, List.of(task))),
				AppLanguage.EN);

		assertThat(some).contains("name=\"Mentoring\" sheetId=\"1\"", "name=\"Tasks\" sheetId=\"2\"", "Afiş &lt;1&gt;")
				.contains("<sheetData><row><c t=\"inlineStr\"><is><t>This sheet has only the teams you oversee");
		assertThat(all).doesNotContain("only the teams you oversee");
	}

	@Test
	void aTitleWithCharactersXmlForbidsDoesNotBreakTheFile() throws IOException {
		String title = "Afiş" + (char) 0x01 + (char) 0xFFFE + (char) 0xFFFF + " 😀";
		Task task = new Task("Ayşe Yıldız", "Medya", title, IskurTaskKind.EVENT, FROM, IskurTaskState.OPEN, null,
				null);

		assertThat(text(new ManagementDetailResponse(FROM, TO, List.of(), new Tasks(true, List.of(task))),
				AppLanguage.EN)).contains("<t>Afiş 😀</t>");
	}

	@ParameterizedTest
	@EnumSource(AppLanguage.class)
	void everyTypeAndStatusHasAName(AppLanguage language) throws IOException {
		List<Task> tasks = new ArrayList<>();
		Arrays.stream(IskurTaskKind.values()).forEach(kind -> Arrays.stream(IskurTaskState.values())
				.forEach(state -> tasks.add(new Task("Ayşe", "Medya", "Afiş", kind, FROM, state, TO, 30))));

		assertThat(text(new ManagementDetailResponse(FROM, TO, List.of(), new Tasks(true, tasks)), language))
				.contains("<t>01.12.2026</t>", "<t>31.12.2026</t>", "<v>0.5</v>")
				.doesNotContain("TEAM_TASK", "OVERDUE");
	}

	/** Every part of the file as one text. */
	private static String text(ManagementDetailResponse detail, AppLanguage language) throws IOException {
		StringBuilder all = new StringBuilder();
		byte[] file = ManagementDetailExport.write(detail, language);
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(file), StandardCharsets.UTF_8)) {
			for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				all.append(new String(zip.readAllBytes(), StandardCharsets.UTF_8));
			}
		}
		return all.toString();
	}
}
