package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.entity.AppUser;

class MessageMailServiceTest {

	private final MailService mailService = mock(MailService.class);
	private final NotificationPreferenceService preferenceService = mock(NotificationPreferenceService.class);
	private final MessageMailService service = new MessageMailService(mailService, preferenceService);

	private AppUser recipient;

	@BeforeEach
	void setUp() {
		recipient = new AppUser();
		recipient.setId(UUID.randomUUID());
		recipient.setFullName("Deniz Kaya");
		recipient.setEmail("deniz@example.invalid");
		recipient.setStatus(UserAccountStatus.APPROVED);
		recipient.setPreferredLanguage(AppLanguage.TR);
		when(mailService.isConfigured()).thenReturn(true);
		when(mailService.link(anyString())).thenAnswer(call -> "https://hocam.example.invalid" + call.getArgument(0));
		when(preferenceService.allows(recipient.getId(), NotificationCategory.MESSAGE)).thenReturn(true);
	}

	@Test
	void sendsTurkishMailWithSenderNameAndLink() {
		service.sendNewMessage(recipient, "Elif Şahin", "/student/peer-mentoring?tab=mine");

		ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
		verify(mailService).sendAfterCommit(eq("deniz@example.invalid"), subject.capture(), body.capture());
		assertThat(subject.getValue()).contains("Elif Şahin");
		assertThat(body.getValue())
				.contains("Merhaba Deniz Kaya")
				.contains("Elif Şahin")
				.contains("https://hocam.example.invalid/student/peer-mentoring?tab=mine");
	}

	@Test
	void sendsEnglishMailWhenRecipientPrefersEnglish() {
		recipient.setPreferredLanguage(AppLanguage.EN);

		service.sendNewMessage(recipient, "Mert Aydın", "/student/messages?channel=abc");

		ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
		verify(mailService).sendAfterCommit(eq("deniz@example.invalid"), subject.capture(), body.capture());
		assertThat(subject.getValue()).isEqualTo("Hocam: Mert Aydın sent you a new message");
		assertThat(body.getValue())
				.contains("Hello Deniz Kaya")
				.contains("Mert Aydın sent you a new message")
				.contains("https://hocam.example.invalid/student/messages?channel=abc");
	}

	@Test
	void fallsBackToTranslatedUnknownSenderWhenNameIsBlankOrNull() {
		service.sendNewMessage(recipient, "\r\n\t\u0000", "/student/messages");

		ArgumentCaptor<String> trSubject = ArgumentCaptor.forClass(String.class);
		verify(mailService).sendAfterCommit(eq("deniz@example.invalid"), trSubject.capture(), anyString());
		assertThat(trSubject.getValue()).contains("Bir kullanıcı");

		recipient.setPreferredLanguage(AppLanguage.EN);
		service.sendNewMessage(recipient, null, "/student/messages");

		ArgumentCaptor<String> enSubject = ArgumentCaptor.forClass(String.class);
		verify(mailService, org.mockito.Mockito.times(2))
				.sendAfterCommit(eq("deniz@example.invalid"), enSubject.capture(), anyString());
		assertThat(enSubject.getValue()).contains("Someone");
	}

	@Test
	void stripsLineBreaksAndControlCharactersFromSenderAndRecipientNames() {
		recipient.setFullName("Deniz\r\nKaya");

		service.sendNewMessage(recipient, "Elif\r\nBcc: evil@example.invalid\u0007", "/student/messages");

		ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
		verify(mailService).sendAfterCommit(eq("deniz@example.invalid"), subject.capture(), body.capture());
		assertThat(subject.getValue()).doesNotContain("\r", "\n", "\u0007");
		assertThat(subject.getValue()).contains("Elif Bcc: evil@example.invalid");
		assertThat(body.getValue())
				.contains("Merhaba Deniz Kaya,")
				.contains("Elif Bcc: evil@example.invalid size yeni bir mesaj gönderdi.");
	}

	@Test
	void rejectsProtocolRelativePathsAndFallsBackToRoot() {
		service.sendNewMessage(recipient, "Elif Şahin", "//evil.example/phish");

		ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
		verify(mailService).sendAfterCommit(eq("deniz@example.invalid"), anyString(), body.capture());
		assertThat(body.getValue())
				.contains("https://hocam.example.invalid/")
				.doesNotContain("evil.example");
	}

	@Test
	void skipsWhenMailIsNotConfiguredWithoutReadingPreferences() {
		when(mailService.isConfigured()).thenReturn(false);

		service.sendNewMessage(recipient, "Elif Şahin", "/student/messages");

		verify(preferenceService, never()).allows(any(), any());
		verify(mailService, never()).sendAfterCommit(anyString(), anyString(), anyString());
	}

	@Test
	void skipsUnapprovedRejectedAndDeletedAccounts() {
		for (UserAccountStatus status : new UserAccountStatus[] {
				UserAccountStatus.PENDING, UserAccountStatus.REJECTED, UserAccountStatus.DELETED }) {
			recipient.setStatus(status);
			service.sendNewMessage(recipient, "Elif Şahin", "/student/messages");
		}

		verify(mailService, never()).sendAfterCommit(anyString(), anyString(), anyString());
	}

	@Test
	void skipsWhenUserMutedMessageNotifications() {
		when(preferenceService.allows(recipient.getId(), NotificationCategory.MESSAGE)).thenReturn(false);

		service.sendNewMessage(recipient, "Elif Şahin", "/student/messages");

		verify(mailService, never()).sendAfterCommit(anyString(), anyString(), anyString());
	}

	@Test
	void swallowsPreferenceErrorsSoMessageSaveNeverRollsBack() {
		when(preferenceService.allows(recipient.getId(), NotificationCategory.MESSAGE))
				.thenThrow(new IllegalStateException("prefs unavailable"));

		assertThatCode(() -> service.sendNewMessage(recipient, "Elif Şahin", "/student/messages"))
				.doesNotThrowAnyException();
	}

	@Test
	void swallowsMailErrorsSoMessageSaveNeverRollsBack() {
		doThrow(new IllegalStateException("mail down"))
				.when(mailService).sendAfterCommit(anyString(), anyString(), anyString());

		assertThatCode(() -> service.sendNewMessage(recipient, "Elif Şahin", "/student/messages"))
				.doesNotThrowAnyException();
	}

	@Test
	void unreadCutoffUsesTheLaterOfReadTimeAndDayFloor() {
		Instant now = Instant.parse("2026-12-11T10:00:00Z");
		Instant dayAgo = now.minus(Duration.ofDays(1));
		Instant recentRead = now.minus(Duration.ofMinutes(15));
		Instant oldRead = now.minus(Duration.ofDays(2));

		assertThat(MessageMailService.unreadCutoff(null, now)).isEqualTo(dayAgo);
		assertThat(MessageMailService.unreadCutoff(oldRead, now)).isEqualTo(dayAgo);
		assertThat(MessageMailService.unreadCutoff(recentRead, now)).isEqualTo(recentRead);
	}
}
