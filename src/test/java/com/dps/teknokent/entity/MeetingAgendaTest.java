package com.dps.teknokent.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class MeetingAgendaTest {

	@Test
	void aPeerSessionsAgendaNamesItsCategoryNotItsCode() {
		MentorshipRequest peer = new MentorshipRequest();
		peer.setSupportArea("CAREER_INTERNSHIP");
		MentorshipRequest startup = new MentorshipRequest();
		startup.setSupportArea("Product strategy");

		assertThat(Meeting.forMentorshipRequest(peer, Instant.parse("2026-12-28T09:00:00Z"), 45).getAgenda())
				.isEqualTo("Kariyer ve Staj — Mentorluk Görüşmesi");
		assertThat(Meeting.agendaFor(startup)).isEqualTo("Product strategy — Mentorluk Görüşmesi");
	}
}
