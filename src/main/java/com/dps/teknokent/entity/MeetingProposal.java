package com.dps.teknokent.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import com.dps.teknokent.domain.MeetingProposalStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "meeting_proposal")
@Getter
@Setter
@NoArgsConstructor
public class MeetingProposal {

	@Id
	private UUID id;

	/** Set for a coordinator's proposal; null when a mentor or a team proposes a new time for their meeting. */
	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "mentorship_id")
	private Mentorship mentorship;

	@Column(name = "program_id")
	private UUID programId;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "organization_id", nullable = false)
	private Organization organization;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "mentor_id", nullable = false)
	private AppUser mentor;

	@Column(name = "proposed_by", nullable = false)
	private UUID proposedBy;

	@Column(name = "scheduled_at", nullable = false)
	private Instant scheduledAt;

	@Column(name = "duration_minutes", nullable = false)
	private int durationMinutes;

	@Column(length = 500)
	private String agenda;

	@Column(name = "replaces_meeting_id")
	private UUID replacesMeetingId;

	/**
	 * Set for a peer match's proposal: confirming it books the session on this request, so it counts as one of the
	 * match's sessions. Null for a startup mentorship's proposals.
	 */
	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "mentorship_request_id")
	private MentorshipRequest mentorshipRequest;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private MeetingProposalStatus status;

	@Column(name = "mentor_accepted_at")
	private Instant mentorAcceptedAt;

	@Column(name = "team_accepted_at")
	private Instant teamAcceptedAt;

	@Column(name = "team_responder_id")
	private UUID teamResponderId;

	@Column(name = "declined_by")
	private UUID declinedBy;

	@Column(name = "decline_reason", length = 500)
	private String declineReason;

	@Column(name = "meeting_id")
	private UUID meetingId;

	@Column(name = "reminded_at")
	private Instant remindedAt;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	public boolean isPending() {
		return status == MeetingProposalStatus.PENDING;
	}
}
