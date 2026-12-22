package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.entity.CoordinatorMessage;

public interface CoordinatorMessageRepository extends JpaRepository<CoordinatorMessage, UUID> {
	List<CoordinatorMessage> findByConversationIdOrderByCreatedAtAsc(UUID conversationId);

	@Query("select new com.dps.teknokent.repository.UserMoment(m.senderId, max(m.createdAt)) from CoordinatorMessage m "
			+ "where m.senderId in :userIds group by m.senderId")
	List<UserMoment> lastMessageOf(@Param("userIds") Collection<UUID> userIds);

	long countByConversationId(UUID conversationId);

	long countByConversationIdAndCreatedAtAfter(UUID conversationId, Instant after);

	boolean existsByConversationIdAndSenderIdIsNotNullAndCreatedAtAfter(UUID conversationId, Instant after);
}
