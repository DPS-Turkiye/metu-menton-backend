package com.dps.teknokent.domain;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Which of the two deployments this backend is: Teknokent's startup mentoring, or ODTÜ's office hours and İŞKUR
 * peer mentoring. Both run the same code against their own database; the edition closes the other side's
 * endpoints and program types so neither deployment serves what belongs to the other.
 */
public enum Edition {

	TEKNOKENT(
			ProgramType.STARTUP_MENTORING,
			EnumSet.of(ProgramType.STARTUP_MENTORING),
			EnumSet.allOf(AiFeature.class),
			EnumSet.allOf(AiFeature.class),
			List.of(
					"/api/admin/programs/*/mentors/*/remove",
					"/api/admin/programs/*/startups/*/move",
					"/api/admin/users/*/delete",
					"/api/assistant/**",
					"/api/auth/institution/otg/**",
					"/api/auth/register/mentor/**",
					"/api/auth/register/member/**",
					"/api/bottlenecks/**",
					"/api/meetings/*/assistant-share/**",
					"/api/organizations/*/bottlenecks/**",
					"/api/organizations/*/progress/**")),

	// CV, syllabus, matching and task handover never send ODTÜ data to an AI provider. The meeting report may, for
	// a peer session both people agreed to record, but only where AI_MEETING_REPORT_ENABLED turns it on: unset, it
	// stays off. New programs are semesters; programs of the older ODTÜ types are still served (V139 converts them).
	ODTU(
			ProgramType.SEMESTER,
			EnumSet.of(ProgramType.SEMESTER, ProgramType.PEER_MENTORING, ProgramType.OFFICE_HOURS),
			EnumSet.of(AiFeature.MEETING_REPORT),
			EnumSet.noneOf(AiFeature.class),
			List.of(
					"/api/peer-mentoring/**",
					"/api/student/**",
					"/api/training/**",
					"/api/badges/**",
					"/api/institution/**",
					"/api/auth/institution/odtu/**",
					"/api/auth/institution/odtu-cas/**",
					"/api/auth/register/student/**",
					"/api/admin/academics/**",
					"/api/admin/students/**",
					"/api/admin/users/*/program",
					"/api/lti/**",
					"/api/office-hours/**",
					"/api/coordinator/programs/*/academics/**",
					"/api/coordinator/programs/*/badges/**",
					"/api/coordinator/programs/*/iskur/**",
					"/api/iskur/**",
					"/api/coordinator/programs/*/management-detail/**",
					"/api/coordinator/programs/*/management-summary/**",
					"/api/coordinator/programs/*/office-hours/**",
					"/api/coordinator/programs/*/peer-categories/**",
					"/api/coordinator/programs/*/peer-requests",
					"/api/coordinator/programs/*/students/*/kind-correction",
					"/api/programs/student-kinds",
					"/api/coordinator/programs/*/peer-sessions/**",
					"/api/coordinator/programs/*/statistics/**",
					"/api/coordinator/programs/*/training/**",
					"/api/coordinator/peer-matches/**",
					"/api/coordinator/iskur/**",
					"/api/coordinator/warnings/**",
					"/api/users/*/badges/**"));

	private final ProgramType newProgramType;
	private final Set<ProgramType> programTypes;
	private final Set<AiFeature> aiFeatures;
	private final Set<AiFeature> aiOnByDefault;
	private final List<String> ownPaths;

	Edition(ProgramType newProgramType, Set<ProgramType> programTypes, Set<AiFeature> aiFeatures,
			Set<AiFeature> aiOnByDefault, List<String> ownPaths) {
		this.newProgramType = newProgramType;
		this.programTypes = programTypes;
		this.aiFeatures = aiFeatures;
		this.aiOnByDefault = aiOnByDefault;
		this.ownPaths = ownPaths;
	}

	public boolean allows(ProgramType type) {
		return type != null && programTypes.contains(type);
	}

	/** The only type a new program of this edition may have. */
	public boolean creates(ProgramType type) {
		return type == newProgramType;
	}

	/** False for an AI feature this edition never runs, whatever its switch says. */
	public boolean allowsAi(AiFeature feature) {
		return aiFeatures.contains(feature);
	}

	/** Whether an allowed AI feature runs when its switch is unset. */
	public boolean runsAiUnlessSwitchedOff(AiFeature feature) {
		return aiOnByDefault.contains(feature);
	}

	/**
	 * True where the transcript bot records only a peer session both people agreed to record (ODTÜ): no other
	 * meeting gets a bot or a stored transcript there, whatever its recording flag says.
	 */
	public boolean recordsOnlyByConsent() {
		return this == ODTU;
	}

	/** Path patterns only this edition serves; every other edition answers 404 for them. */
	public List<String> ownPaths() {
		return ownPaths;
	}

	/** Every path pattern that belongs to another edition, so this one must not serve it. */
	public List<String> closedPaths() {
		return EnumSet.complementOf(EnumSet.of(this)).stream()
				.flatMap(other -> other.ownPaths.stream())
				.toList();
	}

	/**
	 * A blank or unknown value stops the startup: guessing an edition would quietly open the other side's
	 * endpoints on a deployment that was meant to have them closed.
	 */
	public static Edition parse(String value) {
		if (value == null || value.isBlank()) {
			throw new IllegalStateException(
					"app.edition (APP_EDITION) is missing or blank; set it to TEKNOKENT or ODTU.");
		}
		try {
			return valueOf(value.trim().toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException exception) {
			throw new IllegalStateException(
					"app.edition (APP_EDITION) must be TEKNOKENT or ODTU, not '" + value.trim() + "'.", exception);
		}
	}
}
