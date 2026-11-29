package com.dps.teknokent.dto.requests;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.ContactPreference;
import com.dps.teknokent.util.ValidationPatterns;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

// Email is absent: FirebaseBearerFilter matches accounts by it, so changing it
// here would break sign-in. Role/status are the coordinator's, not the owner's.
public record UpdateUserProfileRequest(
		@Nullable UUID actorId,
		@NotBlank @Size(max = 255) String fullName,
		@Size(max = 255) String jobTitle,
		@Size(max = 32) @Pattern(regexp = "^\\+?[0-9]{8,15}$") String phone,
		@Size(max = 5000) String bio,
		@Size(max = 255) @Pattern(regexp = ValidationPatterns.WEB_LINK, message = ValidationPatterns.WEB_LINK_MESSAGE) String linkedinUrl,
		List<@Size(max = 255) String> expertise,
		// Left out, the stored preferences are kept.
		@Size(max = 4) List<@NotNull ContactPreference> contactPreferences) {
}
