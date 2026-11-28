package com.dps.teknokent.service;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * Which startups a mentor may put on their calendar, and which mentors they may bring into a meeting. A mentor
 * plans meetings with a startup they mentor (a running regular mentorship or an accepted request), or with a startup
 * of a program they mentor in; a program meeting is the whole program's, so every other accepted mentor of the
 * program gets their own copy.
 */
@Service
@RequiredArgsConstructor
public class MentorMeetingTargets {

	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MentorshipRepository mentorshipRepository;
	private final ProgramMentorRepository programMentorRepository;
	private final ProgramStartupRepository programStartupRepository;
	private final MenteeProgramService menteeProgramService;

	/** The startup of a mentor's new meeting, and the other mentors who get a copy of it. */
	public record Target(UUID organizationId, Set<UUID> otherMentorIds) {
	}

	/**
	 * Where a mentor's new meeting goes, or why it may not.
	 *
	 * @param mentorshipRequestId one of the mentor's own requests: the meeting is with its startup
	 * @param programId           a program the mentor has joined, when the meeting is a program meeting
	 * @param organizationId      the startup otherwise; with a program it must be one of the program's
	 */
	@Transactional(readOnly = true)
	public Target resolve(UUID mentorId, @Nullable UUID mentorshipRequestId, @Nullable UUID programId,
			@Nullable UUID organizationId) {
		if (mentorshipRequestId != null) {
			MentorshipRequest request = mentorshipRequestRepository.findById(mentorshipRequestId)
					.filter(item -> item.getMentor().getId().equals(mentorId))
					.orElseThrow(() -> new ResourceNotFoundException(
							"Mentorship request not found: " + mentorshipRequestId));
			return new Target(request.getOrganization().getId(), Set.of());
		}
		if (organizationId == null) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingStartupRequired"));
		}
		if (programId == null) {
			if (!mentors(mentorId, organizationId)) {
				throw new ResponseStatusException(HttpStatus.FORBIDDEN,
						Texts.forRequest("error.meetingNoActiveMentorship"));
			}
			return new Target(organizationId, Set.of());
		}
		if (!isAcceptedIn(programId, mentorId)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.meetingNotInProgram"));
		}
		if (programStartupRepository.findByProgramIdAndOrganizationId(programId, organizationId).isEmpty()) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingStartupNotInProgram"));
		}
		Set<UUID> others = new HashSet<>(menteeProgramService.acceptedMentorIds(programId));
		others.remove(mentorId);
		return new Target(organizationId, Set.copyOf(others));
	}

	/** Another mentor who shares a program with the mentor, both accepted in it. */
	@Transactional(readOnly = true)
	public void requireGuestMentor(UUID mentorId, UUID guestId) {
		if (guestId.equals(mentorId)) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingGuestMentorRequired"));
		}
		List<ProgramMentor> own = programMentorRepository.findByMentorIdAndStatusOrderByCreatedAtDesc(mentorId,
				ProgramMentorStatus.ACCEPTED);
		boolean shared = own.stream().anyMatch(membership -> isAcceptedIn(membership.getProgramId(), guestId));
		if (!shared) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.meetingNoSharedProgram"));
		}
	}

	private boolean mentors(UUID mentorId, UUID organizationId) {
		LocalDate today = LocalDate.now(MeetingSlotTimes.APP_ZONE);
		boolean regular = mentorshipRepository.findActiveForMentorOn(mentorId, MentorshipStatus.ACTIVE, today)
				.stream()
				.anyMatch(mentorship -> mentorship.getOrganization().getId().equals(organizationId));
		return regular || mentorshipRequestRepository.existsByMentorIdAndOrganizationIdAndStatusIn(mentorId,
				organizationId, List.of(MentorshipRequestStatus.ACCEPTED));
	}

	private boolean isAcceptedIn(UUID programId, UUID mentorId) {
		return programMentorRepository.findByProgramIdAndMentorId(programId, mentorId)
				.filter(membership -> membership.getStatus() == ProgramMentorStatus.ACCEPTED)
				.isPresent();
	}
}
