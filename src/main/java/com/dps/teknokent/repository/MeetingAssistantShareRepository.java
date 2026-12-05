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

	/**
	 * Every stored transcript and report of a meeting held before {@code before}, whatever its consents say now: a
	 * consent cleared after the session must not keep its recording from being deleted.
	 */
	@Query("select s from MeetingAssistantShare s join s.meeting m where m.scheduledAt < :before")
	List<MeetingAssistantShare> findRecordingsHeldBefore(@Param("before") Instant before);
}
