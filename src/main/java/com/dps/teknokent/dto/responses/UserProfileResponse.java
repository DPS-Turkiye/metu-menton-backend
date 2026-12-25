package com.dps.teknokent.dto.responses;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.ContactPreference;
import com.dps.teknokent.entity.AppUser;

// Separate from UserResponse, which backs /api/auth/me and the session cookie;
// widening that would put a bio and LinkedIn URL into every response using it.
// email: null where PersonAccessService.seesEmail says the caller may not reach the person by e-mail.
public record UserProfileResponse(
		UUID id,
		String fullName,
		@Nullable String email,
		String jobTitle,
		@Nullable String phone,
		String bio,
		String linkedinUrl,
		List<String> expertise,
		List<ContactPreference> contactPreferences) {

	public static UserProfileResponse fromEntity(AppUser user) {
		return new UserProfileResponse(
				user.getId(), user.getFullName(), user.getEmail(), user.getJobTitle(), user.getPhone(),
				user.getBio(), user.getLinkedinUrl(), List.copyOf(user.getExpertise()),
				List.copyOf(user.getContactPreferences()));
	}

	public UserProfileResponse withoutEmail() {
		return new UserProfileResponse(id, fullName, null, jobTitle, phone, bio, linkedinUrl, expertise,
				contactPreferences);
	}

	/** Without the phone number and contact preferences, for someone other than the person or an admin. */
	public static UserProfileResponse withoutContactDetails(AppUser user) {
		return new UserProfileResponse(
				user.getId(), user.getFullName(), user.getEmail(), user.getJobTitle(), null,
				user.getBio(), user.getLinkedinUrl(), List.copyOf(user.getExpertise()), List.of());
	}
}
