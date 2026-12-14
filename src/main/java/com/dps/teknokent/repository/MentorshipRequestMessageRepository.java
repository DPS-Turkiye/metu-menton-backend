package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.dps.teknokent.domain.MentorshipRequestMessageType;
import com.dps.teknokent.entity.MentorshipRequestMessage;

public interface MentorshipRequestMessageRepository extends JpaRepository<MentorshipRequestMessage, UUID> {

	List<MentorshipRequestMessage> findByRequestIdOrderByCreatedAtAsc(UUID requestId);

	List<MentorshipRequestMessage> findByRequestIdInOrderByCreatedAtAsc(Collection<UUID> requestIds);

	boolean existsByRequestIdAndAuthorIdAndCreatedAtAfter(UUID requestId, UUID authorId, Instant after);

	List<MentorshipRequestMessage> findByRequestIdAndAuthorIdAndMessageTypeAndCreatedAtAfter(UUID requestId,
			UUID authorId, MentorshipRequestMessageType messageType, Instant after);
}
