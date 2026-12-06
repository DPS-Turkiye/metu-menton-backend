package com.dps.teknokent.config;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.dps.teknokent.service.GoogleMeetClient;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.auth.oauth2.UserCredentials;

import tools.jackson.databind.json.JsonMapper;

/**
 * Meet links made by one Google account: a Workspace user a service account acts as, or a personal account that
 * signed in once and left a refresh token. Nothing here exists unless a deployment turns it on.
 */
@Configuration
@ConditionalOnProperty(prefix = "app.google-meet", name = "enabled", havingValue = "true")
public class GoogleMeetConfig {

	/** Only meetings this account made: it can neither list nor change anybody else's. */
	private static final List<String> SCOPES = List.of("https://www.googleapis.com/auth/meetings.space.created");

	@Bean
	GoogleMeetClient googleMeetClient(
			@Value("${app.google-meet.base-url}") String baseUrl,
			@Value("${app.google-meet.credentials-json}") String credentialsJson,
			@Value("${app.google-meet.user}") String user,
			@Value("${app.google-meet.access-type}") String accessType,
			@Value("${app.google-meet.oauth.client-id:}") String clientId,
			@Value("${app.google-meet.oauth.client-secret:}") String clientSecret,
			@Value("${app.google-meet.oauth.refresh-token:}") String refreshToken,
			JsonMapper jsonMapper) {
		// Any OAuth value set means OAuth was meant: a missing one is an error naming the OAuth keys, not a silent
		// fall back to the service account.
		boolean oauth = !(clientId.isBlank() && clientSecret.isBlank() && refreshToken.isBlank());
		GoogleCredentials credentials = oauth
				? userCredentials(clientId, clientSecret, refreshToken)
				: credentials(credentialsJson, user);
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(5))
				.build());
		requestFactory.setReadTimeout(Duration.ofSeconds(10));
		RestClient client = RestClient.builder().requestFactory(requestFactory).baseUrl(baseUrl).build();
		return new GoogleMeetClient(client, jsonMapper, () -> accessToken(credentials), accessType);
	}

	/** The service account acting as the Workspace user, which its admin allowed for this one scope. */
	static GoogleCredentials credentials(String json, String user) {
		if (json.isBlank() || user.isBlank()) {
			throw new IllegalStateException("GOOGLE_MEET_CREDENTIALS_JSON and GOOGLE_MEET_USER are required");
		}
		try (ByteArrayInputStream in = new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))) {
			return ServiceAccountCredentials.fromStream(in).createScoped(SCOPES).createDelegated(user.trim());
		} catch (IOException invalid) {
			// The cause could quote the key, so it is left out.
			throw new IllegalStateException("GOOGLE_MEET_CREDENTIALS_JSON is not a valid service account key");
		}
	}

	/**
	 * A personal account (no Workspace) that allowed this one scope through the OAuth client once; the refresh token
	 * carries the scope it was given.
	 */
	static GoogleCredentials userCredentials(String clientId, String clientSecret, String refreshToken) {
		if (clientId.isBlank() || clientSecret.isBlank() || refreshToken.isBlank()) {
			throw new IllegalStateException("GOOGLE_MEET_OAUTH_CLIENT_ID, GOOGLE_MEET_OAUTH_CLIENT_SECRET and "
					+ "GOOGLE_MEET_OAUTH_REFRESH_TOKEN are required together");
		}
		return UserCredentials.newBuilder()
				.setClientId(clientId.trim())
				.setClientSecret(clientSecret.trim())
				.setRefreshToken(refreshToken.trim())
				.build();
	}

	private static String accessToken(GoogleCredentials credentials) {
		try {
			credentials.refreshIfExpired();
		} catch (IOException refused) {
			throw new IllegalStateException("Google refused the Meet account's sign-in: " + refused.getMessage());
		}
		AccessToken token = credentials.getAccessToken();
		if (token == null) {
			throw new IllegalStateException("Google gave the Meet account no access token");
		}
		return token.getTokenValue();
	}
}
