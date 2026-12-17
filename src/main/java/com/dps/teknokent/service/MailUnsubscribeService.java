package com.dps.teknokent.service;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/** The unsubscribe link in an optional mail: the signed token is the proof, so nobody needs to sign in. */
@Service
@RequiredArgsConstructor
public class MailUnsubscribeService {

	private final MailUnsubscribeTokens tokens;
	private final NotificationPreferenceService preferences;
	private final AppUserRepository users;

	/**
	 * Turns off every optional e-mail for the account the token was issued to. Doing it twice changes nothing; an
	 * account erased since the mail went out has nothing left to turn off.
	 */
	@Transactional
	public void unsubscribe(@Nullable String token) {
		UUID userId = tokens.verify(token)
				.orElseThrow(() -> new InvalidRequestException(Texts.forRequest("mail.unsubscribe.invalid")));
		if (users.existsById(userId)) {
			preferences.turnOffEmails(userId);
		}
	}
}
