package com.dps.teknokent.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.entity.AppUserIdentity;

public interface AppUserIdentityRepository extends JpaRepository<AppUserIdentity, UUID> {

	Optional<AppUserIdentity> findByProviderAndPersistentId(String provider, String persistentId);

	boolean existsByUserIdAndProvider(UUID userId, String provider);

	boolean existsByUserIdAndProviderNot(UUID userId, String provider);

	List<AppUserIdentity> findByUserIdIn(Collection<UUID> userIds);

	/** Each account's latest institution login. */
	@Query("select new com.dps.teknokent.repository.UserMoment(i.user.id, max(i.lastLoginAt)) from AppUserIdentity i "
			+ "where i.user.id in :userIds group by i.user.id")
	List<UserMoment> lastLoginOf(@Param("userIds") Collection<UUID> userIds);
}
