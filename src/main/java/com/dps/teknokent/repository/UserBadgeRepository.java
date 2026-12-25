package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.domain.BadgeCode;
import com.dps.teknokent.domain.BadgeStatus;
import com.dps.teknokent.entity.UserBadge;

public interface UserBadgeRepository extends JpaRepository<UserBadge, UUID> {

	List<UserBadge> findByUserIdOrderByAwardedAtDesc(UUID userId);

	List<UserBadge> findByUserIdAndStatusOrderByAwardedAtDesc(UUID userId, BadgeStatus status);

	Optional<UserBadge> findFirstByUserIdAndBadgeCodeAndProgramIdAndStatus(UUID userId, BadgeCode badgeCode,
			UUID programId, BadgeStatus status);

	List<UserBadge> findByProgramIdAndBadgeCodeOrderByAwardedAtDesc(UUID programId, BadgeCode badgeCode);

	List<UserBadge> findByBadgeCodeOrderByAwardedAtDesc(BadgeCode badgeCode);

	/** Any award of the badge, active or not: a rule never awards one again after a revoke. */
	boolean existsByUserIdAndBadgeCode(UUID userId, BadgeCode badgeCode);

	/** At most one award per person, badge and program is active (uq_user_badge_active), so this counts people. */
	@Query("""
			select award.programId as programId, count(award) as total from UserBadge award
			where award.programId in :programIds and award.badgeCode = :badgeCode and award.status = :status
			group by award.programId""")
	List<ProgramTally> countByProgramIdInAndBadgeCodeAndStatus(@Param("programIds") Collection<UUID> programIds,
			@Param("badgeCode") BadgeCode badgeCode, @Param("status") BadgeStatus status);

	List<UserBadge> findByAwardedAtGreaterThanEqualAndAwardedAtLessThan(Instant from, Instant until);

	/**
	 * People whose first ever award of the badge was in the program in [from, until). A semester's launch awards its
	 * mentors' badges again in the next one, and those are not new.
	 */
	@Query("""
			select count(distinct award.userId) from UserBadge award
			where award.programId = :programId and award.badgeCode = :badgeCode
			and award.awardedAt >= :from and award.awardedAt < :until
			and not exists (select 1 from UserBadge earlier where earlier.userId = award.userId
			and earlier.badgeCode = award.badgeCode and earlier.awardedAt < award.awardedAt)""")
	int countFirstAwards(@Param("programId") UUID programId, @Param("badgeCode") BadgeCode badgeCode,
			@Param("from") Instant from, @Param("until") Instant until);
}
