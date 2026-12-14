package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.domain.MeetingProposalStatus;
import com.dps.teknokent.entity.MeetingProposal;

public interface MeetingProposalRepository extends JpaRepository<MeetingProposal, UUID> {

	List<MeetingProposal> findByMentorshipIdOrderByCreatedAtDesc(UUID mentorshipId);

	List<MeetingProposal> findByProgramIdInOrderByCreatedAtDesc(Collection<UUID> programIds);

	boolean existsByMentorshipIdAndStatus(UUID mentorshipId, MeetingProposalStatus status);

	boolean existsByReplacesMeetingIdAndStatus(UUID meetingId, MeetingProposalStatus status);

	List<MeetingProposal> findByStatusAndMentorIdOrderByScheduledAtAsc(MeetingProposalStatus status, UUID mentorId);

	List<MeetingProposal> findByStatusAndOrganizationIdOrderByScheduledAtAsc(
			MeetingProposalStatus status, UUID organizationId);

	/** A peer match's proposals in one state; at most one is pending at a time. */
	List<MeetingProposal> findByMentorshipRequestIdAndStatus(UUID mentorshipRequestId, MeetingProposalStatus status);

	boolean existsByMentorshipRequestIdAndStatus(UUID mentorshipRequestId, MeetingProposalStatus status);

	List<MeetingProposal> findByMentorshipRequestIdInAndStatus(Collection<UUID> mentorshipRequestIds,
			MeetingProposalStatus status);

	/** The pending peer proposals of these mentors still to start: the times they hold. */
	@Query("select p from MeetingProposal p where p.mentor.id in :mentorIds and p.mentorshipRequest is not null"
			+ " and p.status = com.dps.teknokent.domain.MeetingProposalStatus.PENDING and p.scheduledAt > :now")
	List<MeetingProposal> findPendingPeerByMentorIdIn(@Param("mentorIds") Collection<UUID> mentorIds,
			@Param("now") Instant now);

	/** The pending peer proposals of these teams (a student's personal team) still to start. */
	@Query("select p from MeetingProposal p where p.organization.id in :organizationIds"
			+ " and p.mentorshipRequest is not null"
			+ " and p.status = com.dps.teknokent.domain.MeetingProposalStatus.PENDING and p.scheduledAt > :now")
	List<MeetingProposal> findPendingPeerByOrganizationIdIn(@Param("organizationIds") Collection<UUID> organizationIds,
			@Param("now") Instant now);
}
