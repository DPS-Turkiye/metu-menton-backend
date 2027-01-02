package com.dps.teknokent.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.requests.AnswerProgramQuestionRequest;
import com.dps.teknokent.dto.responses.ProgramQuestionResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.StudentProgramQuestionService;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** The İŞKUR question a student without a program answers after their first ODTÜ login. */
@RestController
@RequestMapping("/api/student/program-question")
@RequiredArgsConstructor
@Tag(name = "Student workspace")
public class StudentProgramQuestionController {

	private final StudentProgramQuestionService studentProgramQuestionService;

	@GetMapping
	public ProgramQuestionResponse get() {
		return studentProgramQuestionService.get(CurrentActor.requireSignedIn());
	}

	@PutMapping
	public ProgramQuestionResponse answer(@Valid @RequestBody AnswerProgramQuestionRequest request) {
		return studentProgramQuestionService.answer(CurrentActor.requireSignedIn(), request.iskurStudent());
	}
}
