package com.dps.teknokent.dto.responses;

import java.util.List;

import com.dps.teknokent.domain.ProgramKind;

/** The kinds of student program running now; sign-up asks about İŞKUR only while the other kind is among them. */
public record StudentProgramKindsResponse(List<ProgramKind> running) {
}
