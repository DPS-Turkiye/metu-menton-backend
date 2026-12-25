package com.dps.teknokent.domain;

import java.util.Arrays;
import java.util.Locale;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

/** The board's eight peer-mentoring categories (frontend PeerTopicCategory mirrors them). */
public enum PeerTopicCategory {
	ACADEMIC_DEVELOPMENT("Akademik Gelişim"),
	CAREER_INTERNSHIP("Kariyer ve Staj"),
	TECHNICAL_DIGITAL("Teknik ve Dijital Beceriler"),
	RESEARCH_ACADEMIC_CAREER("Araştırma ve Akademik Kariyer"),
	ENTREPRENEURSHIP("Girişimcilik ve Proje Geliştirme"),
	CAMPUS_LIFE("Üniversite ve Kampüs Yaşamı"),
	PERSONAL_PROFESSIONAL("Kişisel ve Profesyonel Beceriler"),
	INTERNATIONAL("Uluslararası Fırsatlar");

	private final String turkishLabel;

	PeerTopicCategory(String turkishLabel) {
		this.turkishLabel = turkishLabel;
	}

	/** The board's Turkish name, as staff read it in exported files. */
	public String turkishLabel() {
		return turkishLabel;
	}

	/**
	 * The category a stored text names, by code or by the board's Turkish label (a mentor profile's topics are free
	 * text until the peer-mentor wizard stores codes); null for anything else.
	 */
	public static @Nullable PeerTopicCategory fromText(@Nullable String text) {
		if (text == null || text.isBlank()) {
			return null;
		}
		String value = text.trim();
		Locale tr = Locale.forLanguageTag("tr");
		return Arrays.stream(values())
				.filter(category -> category.name().equals(value)
						|| category.turkishLabel.toLowerCase(tr).equals(value.toLowerCase(tr)))
				.findFirst()
				.orElse(null);
	}

	/**
	 * How a stored support area reads in text shared by both sides, such as a meeting's agenda: a peer request's code
	 * becomes its Turkish name, a startup's free text stays as written.
	 */
	public static String nameOf(String supportArea) {
		return labelOf(supportArea, category -> category.turkishLabel);
	}

	/**
	 * A stored support area as text: a peer request's code reads as {@code label} gives its category, a startup's
	 * free text stays as written. The label is the caller's, since a shared agenda is always Turkish while a
	 * notification follows its reader's language.
	 */
	public static String labelOf(String supportArea, Function<PeerTopicCategory, String> label) {
		PeerTopicCategory category = fromCode(supportArea);
		return category == null ? supportArea : label.apply(category);
	}

	/**
	 * The category a stored code names exactly (what a peer request stores); null for a label or anything else, so a
	 * startup's free-text support area never reads as one.
	 */
	public static @Nullable PeerTopicCategory fromCode(@Nullable String code) {
		return code == null ? null
				: Arrays.stream(values()).filter(category -> category.name().equals(code)).findFirst().orElse(null);
	}
}
