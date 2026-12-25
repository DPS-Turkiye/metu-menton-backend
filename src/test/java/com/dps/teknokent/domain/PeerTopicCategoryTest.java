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

	@Test
	void eachCallerChoosesTheLabelOfACodeAndFreeTextNeverGetsOne() {
		assertThat(PeerTopicCategory.labelOf("CAREER_INTERNSHIP", category -> "Career and internships"))
				.isEqualTo("Career and internships");
		assertThat(PeerTopicCategory.labelOf("Product strategy", category -> "never used"))
				.isEqualTo("Product strategy");
	}
}
