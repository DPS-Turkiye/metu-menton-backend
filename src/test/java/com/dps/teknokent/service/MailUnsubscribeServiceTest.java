package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.AppUserRepository;

class MailUnsubscribeServiceTest {

	private static final UUID STUDENT = UUID.fromString("20000000-0000-0000-0000-000000000001");

	private final MailUnsubscribeTokens tokens = new MailUnsubscribeTokens("test-secret");
	private final NotificationPreferenceService preferences = mock(NotificationPreferenceService.class);
	private final AppUserRepository users = mock(AppUserRepository.class);
	private final MailUnsubscribeService service = new MailUnsubscribeService(tokens, preferences, users);

	@Test
	void aValidTokenTurnsOffThatPersonsEmail() {
		when(users.existsById(STUDENT)).thenReturn(true);

		service.unsubscribe(tokens.issue(STUDENT));

		verify(preferences).turnOffEmails(STUDENT);
	}

	@Test
	void anAccountErasedSinceTheMailHasNothingToTurnOff() {
		when(users.existsById(STUDENT)).thenReturn(false);

		service.unsubscribe(tokens.issue(STUDENT));

		verify(preferences, never()).turnOffEmails(any());
	}

	@Test
	void aMadeUpTokenIsRefused() {
		assertThatThrownBy(() -> service.unsubscribe(STUDENT + ".made-up"))
				.isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> service.unsubscribe(null)).isInstanceOf(InvalidRequestException.class);

		verify(preferences, never()).turnOffEmails(any());
	}
}
