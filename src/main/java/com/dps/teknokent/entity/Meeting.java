package com.dps.teknokent.entity;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.annotations.UpdateTimestamp;
import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.PeerSessionCancelCategory;
import com.dps.teknokent.domain.PeerTopicCategory;
import com.dps.teknokent.dto.requests.CreateMeetingRequest;
import com.dps.teknokent.util.TextUtils;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "meeting")
@Getter
@Setter
@NoArgsConstructor
public class Meeting {

	/** A cancel closer to the start than this is recorded as a late cancel. */
	public static final Duration LATE_CANCEL_WINDOW = Duration.ofHours(24);

	public static boolean isLateCancel(Instant start, Instant at) {
		return Duration.between(at, start).compareTo(LATE_CANCEL_WINDOW) < 0;
	}

	/**
	 * The one session among a request's that is still ahead at {@code now}: not cancelled and not over. A peer match
	 * books many sessions over time but only one ahead at a time (migration V156's trigger holds the database to it).
	 */
	public static Optional<Meeting> upcomingAmong(Collection<Meeting> sessions, Instant now) {
		return sessions.stream().filter(meeting -> meeting.isUpcomingAt(now)).findFirst();
	}

	/** Not cancelled and not over yet at {@code now}. */
	public boolean isUpcomingAt(Instant now) {
		return status != MeetingStatus.CANCELLED && scheduledAt.plus(Duration.ofMinutes(durationMinutes)).isAfter(now);
	}

	public static Meeting fromRequest(CreateMeetingRequest request, Organization organization, AppUser mentor) {
		Meeting meeting = new Meeting();
		meeting.organization = organization;
		meeting.mentor = mentor;
		meeting.scheduledAt = request.scheduledAt();
		meeting.durationMinutes = request.durationMinutes();
		meeting.agenda = TextUtils.normalizeOptional(request.agenda());
		meeting.notes = TextUtils.normalizeOptional(request.notes());
		meeting.outcomes = TextUtils.normalizeOptional(request.outcomes());
		meeting.meetLink = TextUtils.normalizeOptional(request.meetLink());
		meeting.transcribeRequested = Boolean.TRUE.equals(request.transcribeRequested());
		meeting.status = request.status();
		return meeting;
	}

	/**
	 * Moves the meeting. Both people agreed to record a peer session at its old time, so a new time needs their
	 * consent again, and no bot goes until they give it. Once the bot has been sent the consents stay: they are what
	 * lets either person delete what it recorded.
	 */
	public void moveTo(Instant start, Integer minutes) {
		boolean moved = !Objects.equals(scheduledAt, start) || !Objects.equals(durationMinutes, minutes);
		scheduledAt = start;
		durationMinutes = minutes;
		if (moved && botDispatchedAt == null && (recordConsentMentorAt != null || recordConsentMenteeAt != null)) {
			recordConsentMentorAt = null;
			recordConsentMenteeAt = null;
			transcribeRequested = false;
		}
	}

	/**
	 * Calls off a session that has not taken place, keeping who did it, when and why. A cancel less than
	 * {@link #LATE_CANCEL_WINDOW} before the start is a late cancel; a session that went with its mentoring never is,
	 * since ending a mentoring is an act of its own. The consents given for it lapse with it, so
	 * nothing could record it if it ever came back; once the bot has been sent they stay, as {@link #moveTo} keeps
	 * them, because they are what lets either person delete what it recorded.
	 */
	public void cancel(AppUser by, Instant at, PeerSessionCancelCategory category, @Nullable String note) {
		status = MeetingStatus.CANCELLED;
		cancelledBy = by;
		cancelledAt = at;
		cancelCategory = category;
		cancelNote = TextUtils.normalizeOptional(note);
		cancelledLate = category != PeerSessionCancelCategory.MENTORING_ENDED && isLateCancel(scheduledAt, at);
		if (botDispatchedAt == null) {
			recordConsentMentorAt = null;
			recordConsentMenteeAt = null;
			transcribeRequested = false;
		}
	}

	public Meeting copyFor(Organization guestOrganization, AppUser guestMentor) {
		Meeting copy = new Meeting();
		copy.copyOf = copyOf != null ? copyOf : this;
		copy.organization = guestOrganization;
		copy.mentor = guestMentor;
		copy.scheduledAt = scheduledAt;
		copy.durationMinutes = durationMinutes;
		copy.agenda = agenda;
		copy.notes = notes;
		copy.outcomes = outcomes;
		copy.meetLink = meetLink;
		copy.place = place;
		copy.transcribeRequested = transcribeRequested;
		copy.botDispatchedAt = botDispatchedAt;
		copy.status = status;
		return copy;
	}

	public static Meeting forLoggedEntry(
			MentorshipRequest request,
			Instant scheduledAt,
			Integer durationMinutes,
			String agenda,
			String notes,
			String outcomes,
			MeetingStatus status,
			String meetLink,
			boolean transcribeRequested) {
		Meeting meeting = new Meeting();
		meeting.mentorshipRequest = request;
		meeting.organization = request.getOrganization();
		meeting.mentor = request.getMentor();
		meeting.scheduledAt = scheduledAt;
		meeting.durationMinutes = durationMinutes;
		meeting.agenda = TextUtils.normalizeOptional(agenda);
		meeting.notes = TextUtils.normalizeOptional(notes);
		meeting.outcomes = TextUtils.normalizeOptional(outcomes);
		meeting.meetLink = TextUtils.normalizeOptional(meetLink);
		meeting.place = request.getMeetingPlace();
		meeting.status = status;
		meeting.transcribeRequested = transcribeRequested;
		return meeting;
	}

	public static Meeting forMentorshipRequest(MentorshipRequest request, MentorAvailabilitySlot slot) {
		return forMentorshipRequest(request, slot.getStartsAt(), slot.getDurationMinutes());
	}

	/** "Kariyer ve Staj — Mentorluk Görüşmesi": a request's session agenda, never a peer category's raw code. */
	public static String agendaFor(MentorshipRequest request) {
		return PeerTopicCategory.nameOf(request.getSupportArea()) + " — Mentorluk Görüşmesi";
	}

	/** A session of the request at a time both sides agreed on, which may no longer be one of the mentor's slots. */
	public static Meeting forMentorshipRequest(MentorshipRequest request, Instant startsAt, int durationMinutes) {
		Meeting meeting = new Meeting();
		meeting.mentorshipRequest = request;
		meeting.organization = request.getOrganization();
		meeting.mentor = request.getMentor();
		meeting.scheduledAt = startsAt;
		meeting.durationMinutes = durationMinutes;
		meeting.agenda = agendaFor(request);
		meeting.place = request.getMeetingPlace();
		meeting.status = MeetingStatus.SCHEDULED;
		return meeting;
	}

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "organization_id", nullable = false)
	private Organization organization;

	/** The meeting a guest copy was made from, so both share one room; null for any other meeting. */
	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "copy_of_id")
	@OnDelete(action = OnDeleteAction.SET_NULL)
	private Meeting copyOf;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "mentor_id")
	private AppUser mentor;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "mentorship_request_id")
	private MentorshipRequest mentorshipRequest;

	@Column(name = "scheduled_at", nullable = false)
	private Instant scheduledAt;

	@Column(name = "duration_minutes", nullable = false)
	private Integer durationMinutes;

	@Column(columnDefinition = "TEXT")
	private String agenda;

	@Column(columnDefinition = "TEXT")
	private String notes;

	@Column(columnDefinition = "TEXT")
	private String outcomes;

	@Column(name = "meet_link", length = 2048)
	private String meetLink;

	/**
	 * Where a face-to-face session is held: the mentor's place when it is booked, else the one named on the request.
	 */
	@Column(length = 200)
	private String place;

	@Column(name = "transcribe_requested", nullable = false)
	private boolean transcribeRequested;

	@Column(name = "bot_dispatched_at")
	private Instant botDispatchedAt;

	/** When a peer session's mentor agreed to record it; null until then or after taking it back. */
	@Column(name = "record_consent_mentor_at")
	private Instant recordConsentMentorAt;

	/** The same for the student who asked for the session. */
	@Column(name = "record_consent_mentee_at")
	private Instant recordConsentMenteeAt;

	/** When one of a recorded peer session's people stopped the bot; what it heard until then is kept. */
	@Column(name = "recording_stopped_at")
	private Instant recordingStoppedAt;

	/** When one of them deleted the recording; nothing of it is shown or stored again. */
	@Column(name = "recording_deleted_at")
	private Instant recordingDeletedAt;

	/** When the transcript is asked for again after the provider could not hand it over; null when none waits. */
	@Column(name = "transcript_retry_at")
	private Instant transcriptRetryAt;

	/** How many times asking for the transcript failed so far. */
	@Column(name = "transcript_attempts", nullable = false)
	private int transcriptAttempts;

	/** When asking for the transcript was given up, about five days after the session. */
	@Column(name = "transcript_failed_at")
	private Instant transcriptFailedAt;

	@Column(name = "reminder_sent_at")
	private Instant reminderSentAt;

	@Column(name = "held_confirmed_at")
	private Instant heldConfirmedAt;

	/** The mentor's "Gelmedi": the mentee did not come. Never set together with {@link #heldConfirmedAt}. */
	@Column(name = "no_show_at")
	private Instant noShowAt;

	/** When the meeting was called off; null unless a person cancelled it (an erased account's meetings have none). */
	@Column(name = "cancelled_at")
	private Instant cancelledAt;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "cancelled_by_id")
	private AppUser cancelledBy;

	@Enumerated(EnumType.STRING)
	@Column(name = "cancel_category", length = 32)
	private PeerSessionCancelCategory cancelCategory;

	/** The canceller's own words; only the program's coordinators and admins read them. */
	@Column(name = "cancel_note", length = 500)
	private String cancelNote;

	@Column(name = "cancelled_late", nullable = false)
	private boolean cancelledLate;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private MeetingStatus status;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;
}
