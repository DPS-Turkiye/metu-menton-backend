package com.dps.teknokent.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerSessionState;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.dto.responses.PageResponse;
import com.dps.teknokent.dto.responses.ProgramPeerSessionsResponse;

class PeerSessionsExportTest {

	@Test
	void writesOneLinePerSessionInIstanbulTimeWithTurkishLabels() {
		ProgramPeerSessionsResponse report = report(List.of(
				new ProgramPeerSessionsResponse.Row(UUID.randomUUID(), Instant.parse("2026-12-10T08:30:00Z"), 45,
						PeerMeetingFormat.ONLINE, PeerTopicCategory.CAREER_INTERNSHIP,
						new ProgramPeerSessionsResponse.Person(UUID.randomUUID(), "Mert Demir"),
						new ProgramPeerSessionsResponse.Person(UUID.randomUUID(), "Ayşe Yıldız"),
						PeerSessionState.HELD, 4.5),
				new ProgramPeerSessionsResponse.Row(UUID.randomUUID(), Instant.parse("2026-12-11T21:00:00Z"), 30,
						null, null, null,
						new ProgramPeerSessionsResponse.Person(UUID.randomUUID(), "Ece Yılmaz"),
						PeerSessionState.NO_SHOW, null)));

		String csv = new String(PeerSessionsExport.write(report, SessionsExport.Format.CSV), StandardCharsets.UTF_8);

		assertThat(csv).contains("10.12.2026", "11:30", "Çevrim içi", "Kariyer ve Staj", "Mert Demir", "Yapıldı",
				"4.5");
		// 21:00 UTC is past midnight in Istanbul.
		assertThat(csv).contains("12.12.2026", "00:00", "Ece Yılmaz", "Gelmedi");
		assertThat(PeerSessionsExport.filename(report, SessionsExport.Format.XLSX))
				.isEqualTo("akran-gorusmeleri-2026-12-01-2026-12-31.xlsx");
		assertThat(PeerSessionsExport.write(report, SessionsExport.Format.XLSX)).isNotEmpty();
	}

	@Test
	void everyStateHasALabel() {
		assertThat(Arrays.stream(PeerSessionState.values()).map(PeerSessionsExport::state))
				.containsExactly("Planlı", "Yapıldı", "Gelmedi", "İşaretlenmedi", "İptal edildi");
	}

	private static ProgramPeerSessionsResponse report(List<ProgramPeerSessionsResponse.Row> rows) {
		return new ProgramPeerSessionsResponse(UUID.randomUUID(), LocalDate.of(2026, 12, 1),
				LocalDate.of(2026, 12, 31), PageResponse.of(rows, 0, rows.size(), rows.size()), List.of(), List.of());
	}
}
