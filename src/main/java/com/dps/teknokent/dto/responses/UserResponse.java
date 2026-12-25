package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.Edition;
import com.dps.teknokent.domain.IdentityKind;
import com.dps.teknokent.domain.ProgramFeature;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Organization;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {@code individualMentee}: a mentee whose current program takes students as teams of one, so their screens drop the
 * startup wording. Filled by /api/auth/me ({@code AppUserService.findSignedIn}) and founder sign-up; false elsewhere.
 * {@code permissions}: every active permission, in {@link UserRole} order; {@code role} is the primary one.
 * {@code personalOrganization}: the organization is an ODTÜ student's hidden team of one; it has no name to show, and
 * it is no startup (the frontend opens no Girişim workspace for it).
 * {@code edition}: which deployment answered; only /api/auth/me fills it, so the frontend can check that it is
 * talking to the backend of its own edition.
 * {@code officeHoursOpen}: whether Office Hours is open to this person (OFFICE_HOURS_ENABLED, or an admin); only
 * /api/auth/me fills it, like {@code edition}.
 * {@code email}: null on another person's account when the caller may not reach them by e-mail (a mentee reading
 * their mentor or their program's coordinator, or a mentor reading their mentee; see
 * {@code PersonAccessService.seesEmail}).
 */
public record UserResponse(
		UUID id,
		@Nullable String email,
		String fullName,
		UserRole role,
		UserAccountStatus status,
		@Nullable UUID organizationId,
		String organizationName,
		String jobTitle,
		Instant signInsRevokedAt,
		boolean individualMentee,
		List<UserRole> permissions,
		List<IdentityKind> institutionKinds,
		boolean personalOrganization,
		@JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Edition edition,
		/* The features of the semester the person is in; empty when they are in none (and at Teknokent). */
		List<ProgramFeature> programFeatures,
		@JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean officeHoursOpen) {

	public UserResponse(UUID id, String email, String fullName, UserRole role, UserAccountStatus status,
			@Nullable UUID organizationId, String organizationName, String jobTitle, Instant signInsRevokedAt,
			boolean individualMentee, List<UserRole> permissions, List<IdentityKind> institutionKinds,
			boolean personalOrganization) {
		this(id, email, fullName, role, status, organizationId, organizationName, jobTitle, signInsRevokedAt,
				individualMentee, permissions, institutionKinds, personalOrganization, null, List.of(), null);
	}

	public UserResponse(UUID id, String email, String fullName, UserRole role, UserAccountStatus status,
			@Nullable UUID organizationId, String organizationName, String jobTitle, Instant signInsRevokedAt,
			boolean individualMentee, List<UserRole> permissions, List<IdentityKind> institutionKinds) {
		this(id, email, fullName, role, status, organizationId, organizationName, jobTitle, signInsRevokedAt,
				individualMentee, permissions, institutionKinds, false);
	}

	public UserResponse(UUID id, String email, String fullName, UserRole role, UserAccountStatus status,
			@Nullable UUID organizationId, String organizationName, String jobTitle, Instant signInsRevokedAt,
			boolean individualMentee) {
		this(id, email, fullName, role, status, organizationId, organizationName, jobTitle, signInsRevokedAt,
				individualMentee, role == null ? List.of() : List.of(role));
	}

	public UserResponse(UUID id, String email, String fullName, UserRole role, UserAccountStatus status,
			@Nullable UUID organizationId, String organizationName, String jobTitle, Instant signInsRevokedAt,
			boolean individualMentee, List<UserRole> permissions) {
		this(id, email, fullName, role, status, organizationId, organizationName, jobTitle, signInsRevokedAt,
				individualMentee, permissions, List.of());
	}

	/**
	 * {@code institutionKinds}: what an institution (ODTÜ) says this person is; empty for everyone else. Filled by /me.
	 */
	public UserResponse withInstitutionKinds(List<IdentityKind> kinds) {
		return new UserResponse(id, email, fullName, role, status, organizationId, organizationName, jobTitle,
				signInsRevokedAt, individualMentee, permissions, List.copyOf(kinds), personalOrganization, edition,
				programFeatures, officeHoursOpen);
	}

	public UserResponse withoutEmail() {
		return new UserResponse(id, null, fullName, role, status, organizationId, organizationName, jobTitle,
				signInsRevokedAt, individualMentee, permissions, institutionKinds, personalOrganization, edition,
				programFeatures, officeHoursOpen);
	}

	public UserResponse withEdition(Edition value) {
		return new UserResponse(id, email, fullName, role, status, organizationId, organizationName, jobTitle,
				signInsRevokedAt, individualMentee, permissions, institutionKinds, personalOrganization, value,
				programFeatures, officeHoursOpen);
	}

	public UserResponse withProgramFeatures(List<ProgramFeature> features) {
		return new UserResponse(id, email, fullName, role, status, organizationId, organizationName, jobTitle,
				signInsRevokedAt, individualMentee, permissions, institutionKinds, personalOrganization, edition,
				List.copyOf(features), officeHoursOpen);
	}

	public UserResponse withOfficeHoursOpen(boolean open) {
		return new UserResponse(id, email, fullName, role, status, organizationId, organizationName, jobTitle,
				signInsRevokedAt, individualMentee, permissions, institutionKinds, personalOrganization, edition,
				programFeatures, open);
	}

	public static UserResponse fromEntity(AppUser user) {
		return fromEntity(user, false);
	}

	public static UserResponse fromEntity(AppUser user, boolean individualMentee) {
		UserAccountStatus status = user.getStatus() == null
				? UserAccountStatus.APPROVED
				: user.getStatus();
		Organization organization = user.getOrganization();
		return new UserResponse(
				user.getId(), user.getEmail(), user.getFullName(), user.getRole(), status,
				organization == null ? null : organization.getId(),
				Organization.visibleName(organization), user.getJobTitle(),
				user.getSignInsRevokedAt(), individualMentee, List.copyOf(user.activePermissions()), List.of(),
				organization != null && organization.isPersonal());
	}
}
