package com.dps.teknokent.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.AppointmentKind;
import com.dps.teknokent.domain.AppointmentStatus;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.PeerMeetingFormat;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.AppointmentResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingAssistantShare;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.PeerMeetingReport;
import com.dps.teknokent.repository.MeetingAssistantShareRepository;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.PeerMeetingReportRepository;

import lombok.RequiredArgsConstructor;

/**
 * The student workspace's appointments: the meetings booked on the student's peer-mentoring requests, as the mentee
 * and as the mentor, plus the requests the student sent that still hold their picked time (Randevularım · Talepler,
 * Figma 3.6). A request no longer holds a time once it is answered or withdrawn, or {@link MentorSlotHolds#HOLD_FOR}
 * after it was sent; it then stays in Mentorluk Al only. Requests the student received as a mentor are answered in
 * Mentorluk Ver, not here.
 */
@Service
@RequiredArgsConstructor
public class PeerAppointmentService {

	private final PeerMentoringService peerMentoringService;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MeetingRepository meetingRepository;
	private final MentorSlotHolds mentorSlotHolds;
	private final MeetingAssistantShareRepository shareRepository;
	private final PeerRecordingService peerRecordingService;
	private final MeetingFeedbackRepository meetingFeedbackRepository;
	private final PeerMeetingReportRepository peerMeetingReportRepository;

	@Transactional(readOnly = true)
	public List<AppointmentResponse> appointments(UUID actorId) {
		AppUser student = peerMentoringService.requireStudent(actorId);
		Map<UUID, MentorshipRequest> requests = new LinkedHashMap<>();
		List<MentorshipRequest> mine = new ArrayList<>(
				mentorshipRequestRepository.findByRequesterIdOrderByCreatedAtDesc(student.getId()));
		mine.addAll(mentorshipRequestRepository.findByMentorIdOrderByCreatedAtDesc(student.getId()));
		mine.stream()
				.filter(request -> PeerTopicCategory.fromText(request.getSupportArea()) != null)
				.forEach(request -> requests.putIfAbsent(request.getId(), request));
		if (requests.isEmpty()) {
			return List.of();
		}
		List<Meeting> meetings = meetingRepository.findByMentorshipRequestIdIn(requests.keySet());
		Set<UUID> booked = meetings.stream().map(meeting -> meeting.getMentorshipRequest().getId())
				.collect(Collectors.toSet());
		List<UUID> meetingIds = meetings.stream().map(Meeting::getId).toList();
		Map<UUID, MeetingAssistantShare> shares = shareRepository.findByMeetingIdIn(meetingIds).stream()
				.collect(Collectors.toMap(share -> share.getMeeting().getId(), share -> share));
		Set<UUID> rated = meetingIds.isEmpty() ? Set.of()
				: meetingFeedbackRepository.findByMeetingIdInAndAuthorId(meetingIds, student.getId()).stream()
						.map(feedback -> feedback.getMeeting().getId()).collect(Collectors.toSet());
		Set<UUID> reportSent = meetingIds.isEmpty() ? Set.of()
				: peerMeetingReportRepository.findByMeetingIdIn(meetingIds).stream()
						.filter(report -> !report.getStatus().editable())
						.map(PeerMeetingReport::getMeetingId).collect(Collectors.toSet());
		Instant now = Instant.now();
		Stream<AppointmentResponse> held = requests.values().stream()
				.filter(request -> request.getRequester().getId().equals(student.getId()))
				// Only one still waiting for the mentor: another answer (a question, other times) isn't "Onay
				// Bekliyor".
				.filter(request -> request.getStatus() == MentorshipRequestStatus.PENDING)
				.filter(request -> !booked.contains(request.getId()))
				.flatMap(request -> MentorSlotHolds.heldTime(request, now)
						.filter(startsAt -> startsAt.isAfter(now))
						.map(startsAt -> toPendingResponse(request, startsAt))
						.stream());
		Stream<AppointmentResponse> sessions = meetings.stream()
				.flatMap(meeting -> Optional.ofNullable(requests.get(meeting.getMentorshipRequest().getId()))
						.map(request -> toResponse(meeting, request, student, shares.get(meeting.getId()),
								rated.contains(meeting.getId()), reportSent.contains(meeting.getId())))
						.stream());
		return Stream.concat(sessions, held)
				.sorted(Comparator.comparing(AppointmentResponse::startsAt))
				.toList();
	}

	/** A sent request at the time it holds, as long as the mentor's slot there runs; its id is the request's. */
	private AppointmentResponse toPendingResponse(MentorshipRequest request, Instant startsAt) {
		AppUser mentor = request.getMentor();
		return new AppointmentResponse(
				request.getId(),
				request.getId(),
				AppointmentKind.PEER_MENTORING,
				UserRole.MENTEE,
				AppointmentStatus.PENDING,
				PeerTopicCategory.fromText(request.getSupportArea()),
				request.getSummary(),
				new AppointmentResponse.Counterpart(mentor.getId(), mentor.getFullName(), null,
						peerMentoringService.departmentOf(mentor.getId(), null)),
				startsAt,
				startsAt.plusSeconds(60L * mentorSlotHolds.minutesAt(mentor.getId(), startsAt)),
				request.getMeetingPlace(),
				null,
				PeerMeetingFormat.of(request.getMeetingMode()),
				null,
				null,
				null,
				null);
	}

	private AppointmentResponse toResponse(Meeting meeting, MentorshipRequest request, AppUser viewer,
			@Nullable MeetingAssistantShare share, boolean rated, boolean reportSent) {
		boolean asMentor = request.getMentor().getId().equals(viewer.getId());
		AppUser other = asMentor ? request.getRequester() : request.getMentor();
		return new AppointmentResponse(
				meeting.getId(),
				request.getId(),
				AppointmentKind.PEER_MENTORING,
				asMentor ? UserRole.MENTOR : UserRole.MENTEE,
				statusOf(meeting.getStatus()),
				PeerTopicCategory.fromText(request.getSupportArea()),
				request.getSummary(),
				new AppointmentResponse.Counterpart(other.getId(), other.getFullName(), null,
						peerMentoringService.departmentOf(other.getId(), null)),
				meeting.getScheduledAt(),
				meeting.getScheduledAt().plusSeconds(60L * meeting.getDurationMinutes()),
				meeting.getPlace(),
				meeting.getMeetLink(),
				PeerMeetingFormat.of(request.getMeetingMode()),
				null,
				null,
				peerRecordingService.state(meeting, request, asMentor, share),
				new AppointmentResponse.Outcome(meeting.getHeldConfirmedAt(), meeting.getNoShowAt(), rated,
						reportSent));
	}

	/** A booked slot is confirmed at once (the mentor published it); a held one stays confirmed in the history. */
	private static AppointmentStatus statusOf(MeetingStatus status) {
		return status == MeetingStatus.CANCELLED ? AppointmentStatus.CANCELLED : AppointmentStatus.CONFIRMED;
	}
}
