package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;

class PeerReportAccessTest {

	private final MentorshipRequestRepository requests = mock(MentorshipRequestRepository.class);
	private final PeerReportAccess access = new PeerReportAccess(mock(PeerMentoringService.class),
			mock(MeetingRepository.class), requests, mock(ProgramMentorRepository.class),
			mock(ProgramRepository.class), mock(PeerReportCalendar.class));

	@Test
	void aDaysActivityStillNamesAMenteeOnceTheMentoringEnded() {
		AppUser mentor = user();
		AppUser mentee = user();
		MentorshipRequest request = request(mentor, mentee, MentorshipRequestStatus.CANCELLED);
		when(requests.findByMentorIdOrderByCreatedAtDesc(mentor.getId())).thenReturn(List.of(request));

		assertThat(access.isMenteeOf(mentor, mentee.getId())).isTrue();
	}

	@Test
	void butNotOneWhoseRequestWasNeverAccepted() {
		AppUser mentor = user();
		AppUser mentee = user();
		when(requests.findByMentorIdOrderByCreatedAtDesc(mentor.getId())).thenReturn(List.of(
				request(mentor, mentee, MentorshipRequestStatus.DECLINED),
				request(mentor, mentee, MentorshipRequestStatus.WITHDRAWN),
				request(mentor, mentee, MentorshipRequestStatus.PENDING)));

		assertThat(access.isMenteeOf(mentor, mentee.getId())).isFalse();
	}

	private static MentorshipRequest request(AppUser mentor, AppUser mentee, MentorshipRequestStatus status) {
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setMentor(mentor);
		request.setRequester(mentee);
		request.setSupportArea("CAREER_INTERNSHIP");
		request.setStatus(status);
		return request;
	}

	private static AppUser user() {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		return user;
	}
}
