package com.dps.teknokent.dto.requests;

import jakarta.validation.constraints.NotNull;

/** "Are you an İŞKUR student?", answered by a student who has no program yet. */
public record AnswerProgramQuestionRequest(@NotNull Boolean iskurStudent) {
}
