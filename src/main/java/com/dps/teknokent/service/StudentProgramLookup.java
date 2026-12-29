package com.dps.teknokent.service;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.ProgramKind;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.dto.responses.StudentProgramKindsResponse;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The program an ODTÜ student joins: the running one of their kind, İŞKUR or peer mentoring outside it. E-mail
 * sign-up and ODTÜ's own login both ask here, so a student lands in the same place whichever way they came. While no
 * program outside İŞKUR runs nobody is asked, and a student joins the one running program.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StudentProgramLookup {

	public static final String NO_STUDENT_PROGRAM = "NO_STUDENT_PROGRAM";
	public static final String SEVERAL_STUDENT_PROGRAMS = "SEVERAL_STUDENT_PROGRAMS";
	public static final String ISKUR_ANSWER_REQUIRED = "ISKUR_ANSWER_REQUIRED";

	private static final Set<ProgramType> STUDENT_TYPES = EnumSet.of(ProgramType.SEMESTER,
			ProgramType.PEER_MENTORING);

	private final ProgramRepository programs;

	/**
	 * Every running student program: the active semesters, or a peer mentoring program from before semesters. One with
	 * Office Hours alone counts only when nothing else runs: Office Hours are open to students of any program.
	 */
	public List<Program> running() {
		List<Program> running = programs.findByProgramTypeIn(STUDENT_TYPES).stream()
				.filter(program -> program.getStatus() == ProgramStatus.ACTIVE)
				.toList();
		List<Program> peer = running.stream().filter(program -> program.kind() != ProgramKind.OTHER).toList();
		return peer.isEmpty() ? running : peer;
	}

	@Transactional(readOnly = true)
	public StudentProgramKindsResponse runningKinds() {
		return new StudentProgramKindsResponse(running().stream()
				.map(Program::kind)
				.filter(kind -> kind != ProgramKind.OTHER)
				.distinct()
				.sorted()
				.toList());
	}

	/** Whether a new student has to say if they are an İŞKUR student. */
	public boolean asksAboutIskur() {
		return running().stream().anyMatch(program -> program.kind() == ProgramKind.PEER_MENTORING);
	}

	/**
	 * The program for this answer; {@code null} is a student nobody asked. With none running, or more than one, there
	 * is no right guess: the student only hears that sign-up is closed, and the log says why.
	 */
	public Program require(@Nullable Boolean iskurStudent) {
		if (iskurStudent == null && asksAboutIskur()) {
			throw new ConflictException(Texts.forRequest("error.iskurAnswerRequired"), ISKUR_ANSWER_REQUIRED);
		}
		return iskurStudent == null
				? only(running(), "error.studentSignupClosed")
				: require(iskurStudent ? ProgramKind.ISKUR : ProgramKind.PEER_MENTORING,
						"error.studentSignupKindClosed");
	}

	/** The one running program of {@code kind}, or a 409 saying {@code closedKey}. */
	Program require(ProgramKind kind, String closedKey) {
		return only(running().stream().filter(program -> program.kind() == kind).toList(), closedKey);
	}

	private static Program only(List<Program> candidates, String closedKey) {
		if (candidates.size() == 1) {
			return candidates.getFirst();
		}
		log.warn("No student program to join: {} running, exactly one is needed", candidates.size());
		throw new ConflictException(Texts.forRequest(closedKey),
				candidates.isEmpty() ? NO_STUDENT_PROGRAM : SEVERAL_STUDENT_PROGRAMS);
	}
}
