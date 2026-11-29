package com.dps.teknokent.config;

import org.springframework.context.annotation.Configuration;

import com.dps.teknokent.security.SessionTokenService;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Contact;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.annotations.servers.Server;

/**
 * A caller signs in one of two ways, and either one is enough: the API's own session cookie (what the browser sends),
 * or a Firebase ID token as a bearer token (what the frontend exchanges for that session, and what onboarding sends
 * before an account exists).
 */
@Configuration
@OpenAPIDefinition(info = @Info(title = "Teknokent REST API", version = "v1", description = "Interactive API documentation for the Teknokent backend", contact = @Contact(name = "Teknokent Support", email = "support@teknokent.com")), servers = @Server(url = "/", description = "Current server"), security = {
		@SecurityRequirement(name = SwaggerConfig.SESSION_COOKIE),
		@SecurityRequirement(name = SwaggerConfig.FIREBASE_BEARER) })
@SecurityScheme(name = SwaggerConfig.SESSION_COOKIE, type = SecuritySchemeType.APIKEY, in = SecuritySchemeIn.COOKIE, paramName = SessionTokenService.COOKIE_NAME, description = "The API's session cookie, issued by POST /api/auth/session")
@SecurityScheme(name = SwaggerConfig.FIREBASE_BEARER, type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT", description = "A Firebase ID token")
public class SwaggerConfig {

	static final String SESSION_COOKIE = "sessionCookie";
	static final String FIREBASE_BEARER = "firebaseBearer";
}
