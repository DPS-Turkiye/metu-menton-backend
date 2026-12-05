package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.entity.MeetingAssistantShare;

public interface MeetingAssistantShareRepository extends JpaRepository<MeetingAssistantShare, UUID> {

	Optional<MeetingAssistantShare> findByMeetingId(UUID meetingId);

	List<MeetingAssistantShare> findByMeetingIdIn(Collection<UUID> meetingIds);

	/** Recordings of peer sessions both people agreed to record, held before {@code before}. */
	@Query("""
			select s from MeetingAssistantShare s join s.meeting m
			where m.recordConsentMentorAt is not null and m.recordConsentMenteeAt is not null
			and m.scheduledAt < :before""")
	List<MeetingAssistantShare> findPeerRecordingsBefore(@Param("before") Instant before);
}
