package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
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

	/** The times proposed for the peer matches a student asked for, whatever team they are on now. */
	List<MeetingProposal> findByStatusAndMentorshipRequestRequesterIdOrderByScheduledAtAsc(
			MeetingProposalStatus status, UUID requesterId);

	/** A peer match's proposals in one state; at most one is pending at a time. */
	List<MeetingProposal> findByMentorshipRequestIdAndStatus(UUID mentorshipRequestId, MeetingProposalStatus status);

	boolean existsByMentorshipRequestIdAndStatus(UUID mentorshipRequestId, MeetingProposalStatus status);

	/** A pending time for the match still to come; one whose time passed unanswered no longer counts. */
	boolean existsByMentorshipRequestIdAndStatusAndScheduledAtAfter(UUID mentorshipRequestId,
			MeetingProposalStatus status, Instant after);

	/** The two students of a peer match's proposal; empty for any other proposal. */
	@Query("select p.mentor.id as mentorId, r.requester.id as requesterId from MeetingProposal p"
			+ " join p.mentorshipRequest r where p.id = :id")
	Optional<PeerParties> findPeerPartiesById(@Param("id") UUID id);

	interface PeerParties {
		UUID getMentorId();

		UUID getRequesterId();
	}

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
