package com.dps.teknokent.service;

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MeetingRoomAccessService {

	private final MeetingRepository meetingRepository;
	private final AppUserRepository appUserRepository;

	@Transactional(readOnly = true)
	public boolean isMeetingVisibleTo(UUID meetingId, UUID organizationId) {
		return meetingRepository.existsByIdAndOrganizationId(meetingId, organizationId);
	}

	/**
	 * Like {@link #isMeetingVisibleTo(UUID, UUID)}, and the caller must also take part in the meeting: a member of
	 * its team or its mentor.
	 */
	@Transactional(readOnly = true)
	public boolean isMeetingVisibleTo(UUID meetingId, UUID organizationId, UUID callerId) {
		if (!isMeetingVisibleTo(meetingId, organizationId)) {
			return false;
		}
		boolean mentor = meetingRepository.findById(meetingId)
				.map(meeting -> meeting.getMentor() != null && callerId.equals(meeting.getMentor().getId()))
				.orElse(false);
		return mentor || appUserRepository.findById(callerId)
				.filter(user -> user.getOrganization() != null
						&& organizationId.equals(user.getOrganization().getId()))
				.isPresent();
	}

	/**
	 * Whether a socket for a sign-in that began at {@code signedInAt} may keep working in the organization's
	 * meeting rooms: the account is still approved, still on that team, and no admin ended its sign-ins since.
	 */
	@Transactional(readOnly = true)
	public boolean isStillMemberOf(UUID userId, UUID organizationId, Instant signedInAt) {
		return appUserRepository.findById(userId)
				.filter(user -> user.getStatus() == UserAccountStatus.APPROVED)
				.filter(user -> user.getOrganization() != null
						&& organizationId.equals(user.getOrganization().getId()))
				.filter(user -> user.getSignInsRevokedAt() == null
						|| user.getSignInsRevokedAt().isBefore(signedInAt))
				.isPresent();
	}
}
