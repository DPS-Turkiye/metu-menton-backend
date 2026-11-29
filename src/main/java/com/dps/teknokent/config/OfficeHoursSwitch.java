package com.dps.teknokent.config;

import java.util.Collection;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.dps.teknokent.domain.UserRole;

/**
 * OFFICE_HOURS_ENABLED, as /api/auth/me reports it to the frontend: Office Hours is open to everyone once it is
 * switched on, and to the admin always. The same switch as {@code OfficeHoursComingSoonFilter}, which enforces it.
 */
@Component
public class OfficeHoursSwitch {

	private final boolean enabled;

	public OfficeHoursSwitch(@Value("${app.office-hours.enabled:false}") boolean enabled) {
		this.enabled = enabled;
	}

	public boolean openFor(Collection<UserRole> permissions) {
		return enabled || permissions.contains(UserRole.ADMIN);
	}
}
