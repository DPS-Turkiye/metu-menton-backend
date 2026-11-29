package com.dps.teknokent.config;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.OfficeHoursUserRepository;
import com.dps.teknokent.security.DisabledFirebaseTokenVerifier;
import com.dps.teknokent.security.DisabledLoginProvisioner;
import com.dps.teknokent.security.FirebaseAdminTokenVerifier;
import com.dps.teknokent.security.FirebaseBearerFilter;
import com.dps.teknokent.security.FirebaseLoginProvisioner;
import com.dps.teknokent.security.FirebaseTokenVerifier;
import com.dps.teknokent.security.LoginProvisioner;
import com.dps.teknokent.security.SessionTokenService;
import com.google.firebase.auth.FirebaseAuth;

@Configuration
@EnableConfigurationProperties(FirebaseProperties.class)
public class FirebaseAuthConfig {

	@Bean
	FirebaseTokenVerifier firebaseTokenVerifier(FirebaseProperties properties) {
		if (!properties.enabled()) {
			return new DisabledFirebaseTokenVerifier();
		}
		return new FirebaseAdminTokenVerifier(properties);
	}

	@Bean
	LoginProvisioner loginProvisioner(FirebaseProperties properties) {
		if (!properties.enabled()) {
			return new DisabledLoginProvisioner();
		}
		return new FirebaseLoginProvisioner(FirebaseAuth.getInstance(FirebaseApps.named(properties)));
	}

	/** The session cookie's signer; without SESSION_SIGNING_KEY (32+ bytes) sessions are off. */
	@Bean
	SessionTokenService sessionTokenService(
			@Value("${app.session.signing-key:}") String signingKey,
			@Value("${app.session.ttl:12h}") Duration ttl) {
		return new SessionTokenService(signingKey, ttl, Clock.systemUTC());
	}

	@Bean
	FirebaseBearerFilter firebaseBearerFilter(
			FirebaseTokenVerifier firebaseTokenVerifier,
			AppUserRepository appUserRepository,
			SessionTokenService sessionTokenService,
			ObjectProvider<OfficeHoursUserRepository> officeHoursUsers,
			@Value("${app.browser.allowed-origins}") String[] allowedOrigins) {
		// Web-layer tests load this configuration without JPA; with no repository no office-hours session passes.
		OfficeHoursUserRepository people = officeHoursUsers.getIfAvailable();
		Predicate<UUID> officeHoursPersonExists = people == null ? person -> false : people::existsById;
		return new FirebaseBearerFilter(firebaseTokenVerifier, appUserRepository, sessionTokenService,
				List.of(allowedOrigins), officeHoursPersonExists);
	}

	@Bean
	FilterRegistrationBean<FirebaseBearerFilter> firebaseBearerFilterRegistration(FirebaseBearerFilter filter) {
		FilterRegistrationBean<FirebaseBearerFilter> registration = new FilterRegistrationBean<>(filter);
		registration.setEnabled(false);
		return registration;
	}
}
