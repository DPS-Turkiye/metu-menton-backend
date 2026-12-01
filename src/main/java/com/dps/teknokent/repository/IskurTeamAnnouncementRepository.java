package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.entity.IskurTeamAnnouncement;

public interface IskurTeamAnnouncementRepository extends JpaRepository<IskurTeamAnnouncement, UUID> {

	List<IskurTeamAnnouncement> findByProgramId(UUID programId);

	Optional<IskurTeamAnnouncement> findByProgramIdAndUserId(UUID programId, UUID userId);

	/** A mail replaced by a newer one is in no row any more, so its late failure marks nothing. */
	@Transactional
	@Modifying
	@Query("update IskurTeamAnnouncement a set a.mailFailedAt = :at where a.mailId = :mailId")
	int markMailFailed(@Param("mailId") UUID mailId, @Param("at") Instant at);
}
