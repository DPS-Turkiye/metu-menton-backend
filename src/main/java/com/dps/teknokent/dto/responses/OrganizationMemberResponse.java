package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Organization;

/** A {@link UserResponse} plus what only makes sense relative to the team. */
public record OrganizationMemberResponse(
		UUID id,
		@Nullable String email,
		String fullName,
		UserRole role,
		UserAccountStatus status,
		UUID organizationId,
		String organizationName,
		String jobTitle,
		boolean founder,
		Instant joinedAt) {

	public static OrganizationMemberResponse fromEntity(AppUser user, Organization organization) {
		UserAccountStatus status = user.getStatus() == null
				? UserAccountStatus.APPROVED
				: user.getStatus();
		boolean founder = organization.getFounder() != null
				&& organization.getFounder().getId().equals(user.getId());
		return new OrganizationMemberResponse(
				user.getId(), user.getEmail(), user.getFullName(), user.getRole(), status,
				organization.getId(), Organization.visibleName(organization), user.getJobTitle(), founder,
				user.getCreatedAt());
	}

	/** For a mentor of the startup: everything but the e-mail. */
	public OrganizationMemberResponse withoutEmail() {
		return new OrganizationMemberResponse(id, null, fullName, role, status, organizationId, organizationName,
				jobTitle, founder, joinedAt);
	}
}
