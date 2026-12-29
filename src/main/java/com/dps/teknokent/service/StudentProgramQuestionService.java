package com.dps.teknokent.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.ProgramQuestionResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * "Are you an İŞKUR student?" for a student whose ODTÜ login made the account before anyone could ask. The answer is
 * given once and puts them into the running program of that kind; correcting it is the coordinator's
 * ({@link AdminStudentProgramService#correctKind}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StudentProgramQuestionService {

	public static final String NOT_ASKED = "PROGRAM_QUESTION_NOT_OPEN";

	private final DomainLookupService domainLookupService;
	private final StudentProgramLookup studentPrograms;
	private final ProgramRepository programs;
	private final AppUserRepository users;

	@Transactional(readOnly = true)
	public ProgramQuestionResponse get(UUID actorId) {
		return new ProgramQuestionResponse(isOpenFor(domainLookupService.requireUser(actorId))
				&& !studentPrograms.runningKinds().running().isEmpty());
	}

	@Transactional
	public ProgramQuestionResponse answer(UUID actorId, boolean iskurStudent) {
		// As a move does: the program picked here is not completed by a launch before the student is in it.
		programs.lockAllOfType(ProgramType.SEMESTER);
		AppUser student = domainLookupService.requireUser(actorId);
		if (!isOpenFor(student)) {
			throw new ConflictException(Texts.forRequest("error.programQuestionNotOpen"), NOT_ASKED);
		}
		Program program = studentPrograms.require(iskurStudent);
		student.setProgramId(program.getId());
		student.setProgramQuestionOpen(false);
		users.save(student);
		log.info("Student {} answered the İŞKUR question with {} and joined {}", actorId, iskurStudent,
				program.getId());
		return new ProgramQuestionResponse(false);
	}

	private static boolean isOpenFor(AppUser user) {
		return user.isProgramQuestionOpen() && user.getProgramId() == null && user.has(UserRole.MENTEE);
	}
}
