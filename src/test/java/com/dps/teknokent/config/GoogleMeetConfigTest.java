package com.dps.teknokent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.dps.teknokent.service.GoogleMeetClient;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.UserCredentials;

import tools.jackson.databind.json.JsonMapper;

class GoogleMeetConfigTest {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withBean(JsonMapper.class, () -> JsonMapper.builder().build())
			.withUserConfiguration(GoogleMeetConfig.class);

	@Test
	void isOffUnlessTheDeploymentTurnsItOn() {
		runner.run(context -> assertThat(context).doesNotHaveBean(GoogleMeetClient.class));
	}

	@Test
	void refusesToStartWithoutTheAccount() {
		assertThatThrownBy(() -> GoogleMeetConfig.credentials("", "meet@example.invalid"))
				.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> GoogleMeetConfig.credentials("{}", " ")).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void aPersonalAccountSignsInWithItsOAuthClientAndRefreshToken() {
		GoogleCredentials credentials = GoogleMeetConfig.userCredentials(" client-id ", "client-secret",
				"refresh-token");

		assertThat(credentials).isInstanceOfSatisfying(UserCredentials.class, user -> {
			assertThat(user.getClientId()).isEqualTo("client-id");
			assertThat(user.getRefreshToken()).isEqualTo("refresh-token");
		});
	}

	@Test
	void aPersonalAccountNeedsAllThreeOAuthValuesAndNamesNoneOfThem() {
		assertThatThrownBy(() -> GoogleMeetConfig.userCredentials("", "do-not-show", "refresh-token"))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageNotContaining("do-not-show");
		assertThatThrownBy(() -> GoogleMeetConfig.userCredentials("client-id", " ", "refresh-token"))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void aRefreshTokenStartsTheClientWithoutAServiceAccount() {
		runner.withPropertyValues(
				"app.google-meet.enabled=true",
				"app.google-meet.base-url=https://meet.example.invalid",
				"app.google-meet.credentials-json=",
				"app.google-meet.user=",
				"app.google-meet.access-type=OPEN",
				"app.google-meet.oauth.client-id=client-id",
				"app.google-meet.oauth.client-secret=client-secret",
				"app.google-meet.oauth.refresh-token=refresh-token")
				.run(context -> assertThat(context).hasSingleBean(GoogleMeetClient.class));
	}

	@Test
	void aPartialOAuthConfigFailsOnTheOAuthKeysInsteadOfFallingBackToTheServiceAccount() {
		runner.withPropertyValues(
				"app.google-meet.enabled=true",
				"app.google-meet.base-url=https://meet.example.invalid",
				"app.google-meet.credentials-json=",
				"app.google-meet.user=",
				"app.google-meet.access-type=OPEN",
				"app.google-meet.oauth.client-id=client-id",
				"app.google-meet.oauth.client-secret=client-secret",
				"app.google-meet.oauth.refresh-token=")
				.run(context -> assertThat(context).getFailure()
						.rootCause()
						.isInstanceOf(IllegalStateException.class)
						.hasMessageContaining("GOOGLE_MEET_OAUTH_REFRESH_TOKEN")
						.hasMessageNotContaining("GOOGLE_MEET_CREDENTIALS_JSON"));
	}

	@Test
	void aBrokenKeyIsReportedWithoutItsContents() {
		assertThatThrownBy(
				() -> GoogleMeetConfig.credentials("{\"private_key\":\"do-not-show\"}", "meet@example.invalid"))
				.isInstanceOf(IllegalStateException.class)
				.hasNoCause()
				.hasMessageNotContaining("do-not-show");
	}
}
