package com.dps.teknokent.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PeerTopicCategoryTest {

	@Test
	void aPeerCodeReadsAsItsTurkishNameAndAnyOtherTextAsWritten() {
		assertThat(PeerTopicCategory.nameOf("CAREER_INTERNSHIP")).isEqualTo("Kariyer ve Staj");
		assertThat(PeerTopicCategory.nameOf("Product strategy")).isEqualTo("Product strategy");
		// Only the exact code: a label or a lower-case code is someone's own text.
		assertThat(PeerTopicCategory.nameOf("career_internship")).isEqualTo("career_internship");
	}
}
