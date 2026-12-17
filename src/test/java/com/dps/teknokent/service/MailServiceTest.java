package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.entity.AppUser;

import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.MessageHeader;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;
import software.amazon.awssdk.services.sesv2.model.SesV2Exception;

class MailServiceTest {

	private final SesV2Client sesClient = mock(SesV2Client.class);
	private final MailTransport transport = new SesMailTransport(sesClient);
	private final NotificationPreferenceService preferences = mock(NotificationPreferenceService.class);
	private final MailUnsubscribeTokens tokens = new MailUnsubscribeTokens("test-secret");

	@Test
	void sendsFromTheConfiguredAddress() {
		MailService mailService = mailService(transport, "noreply@menton.com.tr", "https://menton.com.tr",
				Runnable::run, List.of());

		mailService.sendAfterCommit("mentor@tekno.com", "Yeni mentorluk talebi", "Merhaba");

		ArgumentCaptor<SendEmailRequest> captor = ArgumentCaptor.forClass(SendEmailRequest.class);
		verify(sesClient).sendEmail(captor.capture());
		SendEmailRequest sent = captor.getValue();
		assertThat(sent.fromEmailAddress()).isEqualTo("noreply@menton.com.tr");
		assertThat(sent.destination().toAddresses()).containsExactly("mentor@tekno.com");
		assertThat(sent.content().simple().subject().data()).isEqualTo("Yeni mentorluk talebi");
		assertThat(sent.content().simple().body().text().data()).isEqualTo("Merhaba");
	}

	@Test
	void sendsAfterTheCommitOnAnotherThreadSoTheConnectionIsReleasedFirst() {
		List<Runnable> queued = new ArrayList<>();
		MailService mailService = mailService(transport, "noreply@menton.com.tr", "https://menton.com.tr",
				queued::add, List.of());
		TransactionSynchronizationManager.initSynchronization();
		try {
			mailService.sendAfterCommit("mentor@tekno.com", "Konu", "Metin");
			TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
		} finally {
			TransactionSynchronizationManager.clearSynchronization();
		}

		verify(sesClient, never()).sendEmail(any(SendEmailRequest.class));
		assertThat(queued).hasSize(1);
		queued.getFirst().run();
		verify(sesClient).sendEmail(any(SendEmailRequest.class));
	}

	@Test
	void stillSendsAfterTheCommitWhenTheExecutorIsShuttingDown() {
		MailService mailService = mailService(transport, "noreply@menton.com.tr", "https://menton.com.tr",
				task -> {
					throw new java.util.concurrent.RejectedExecutionException("closed");
				}, List.of());
		TransactionSynchronizationManager.initSynchronization();
		try {
			mailService.sendAfterCommit("mentor@tekno.com", "Konu", "Metin");
			TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
		} finally {
			TransactionSynchronizationManager.clearSynchronization();
		}

		verify(sesClient).sendEmail(any(SendEmailRequest.class));
	}

	@Test
	void sendsNothingWithoutASenderAddress() {
		MailService mailService = mailService(transport, "", "https://menton.com.tr", Runnable::run, List.of());

		mailService.sendAfterCommit("mentor@tekno.com", "Konu", "Metin");

		verify(sesClient, never()).sendEmail(any(SendEmailRequest.class));
	}

	@Test
	void sendsNothingWithoutARecipient() {
		MailService mailService = mailService(transport, "noreply@menton.com.tr", "https://menton.com.tr",
				Runnable::run, List.of());

		mailService.sendAfterCommit(" ", "Konu", "Metin");

		verify(sesClient, never()).sendEmail(any(SendEmailRequest.class));
	}

	@Test
	void keepsGoingWhenSesRejectsTheEmail() {
		MailService mailService = mailService(transport, "noreply@menton.com.tr", "https://menton.com.tr",
				Runnable::run, List.of());
		when(sesClient.sendEmail(any(SendEmailRequest.class)))
				.thenThrow(SesV2Exception.builder().message("Email address is not verified.").build());

		assertThatCode(() -> mailService.sendAfterCommit("mentor@tekno.com", "Konu", "Metin"))
				.doesNotThrowAnyException();
	}

	@Test
	void sendNowSaysWhetherSesAcceptedTheEmail() {
		MailService mailService = mailService(transport, "noreply@menton.com.tr", "https://menton.com.tr",
				Runnable::run, List.of());
		assertThat(mailService.sendNow("lead@team.co", "Konu", "Metin")).isTrue();

		when(sesClient.sendEmail(any(SendEmailRequest.class)))
				.thenThrow(SesV2Exception.builder().message("Email address is not verified.").build());
		assertThat(mailService.sendNow("lead@team.co", "Konu", "Metin")).isFalse();
		assertThat(mailService(transport, "", "https://menton.com.tr", Runnable::run, List.of()).sendNow(
				"lead@team.co",
				"Konu", "Metin"))
				.isFalse();
	}

	@Test
	void buildsLinksWithoutADoubleSlash() {
		MailService mailService = mailService(transport, "", "https://menton.com.tr/", Runnable::run, List.of());

		assertThat(mailService.link("/mentor-dashboard")).isEqualTo("https://menton.com.tr/mentor-dashboard");
	}

	@Test
	void sendsNothingWhenMailIsSwitchedOff() {
		MailService mailService = mailService(new DisabledMailTransport(), "noreply@example.test",
				"https://menton.example.test", Runnable::run, List.of());

		assertThat(mailService.isConfigured()).isFalse();
		assertThat(mailService.sendNow("student@example.test", "Konu", "Metin")).isFalse();
		assertThatCode(() -> mailService.sendAfterCommit("student@example.test", "Konu", "Metin"))
				.doesNotThrowAnyException();
	}

	@Test
	void theLogTransportWorksWithoutASenderAddress() {
		MailService mailService = mailService(new LogMailTransport(), "", "https://menton.example.test",
				Runnable::run, List.of());

		assertThat(mailService.isConfigured()).isTrue();
		assertThat(mailService.sendNow("student@example.test", "Konu", "Metin")).isTrue();
	}

	@Test
	void neverMailsASkippedDomainAndSaysItIsDone() {
		MailService mailService = mailService(transport, "noreply@menton.com.tr", "https://menton.com.tr",
				Runnable::run, List.of(" Hocam-Test.metu.edu.tr ", ""));

		assertThat(mailService.reaches("ogrenci@hocam-test.metu.edu.tr")).isFalse();
		assertThat(mailService.sendNow("ogrenci@HOCAM-TEST.metu.edu.tr", "Konu", "Metin")).isTrue();
		verify(sesClient, never()).sendEmail(any(SendEmailRequest.class));

		assertThat(mailService.reaches("ogrenci@metu.edu.tr")).isTrue();
		assertThat(mailService.reaches(" ")).isFalse();
	}

	@Test
	void namesTheSenderAndWhereRepliesGo() {
		MailService mailService = new MailService(transport, "hocam@example.test", "hocam", " help@example.test ",
				"https://hocam.example.test", Runnable::run, List.of(), preferences, tokens);

		mailService.sendNow("student@example.test", "Konu", "Metin");

		SendEmailRequest sent = sentRequest();
		assertThat(sent.fromEmailAddress()).isEqualTo("hocam <hocam@example.test>");
		assertThat(sent.replyToAddresses()).containsExactly("help@example.test");
		assertThat(sent.content().simple().headers()).isEmpty();
	}

	@Test
	void encodesASendersNameOutsideAscii() {
		MailService mailService = new MailService(transport, "hocam@example.test", "ODTÜ hocam", "",
				"https://hocam.example.test", Runnable::run, List.of(), preferences, tokens);

		mailService.sendNow("student@example.test", "Konu", "Metin");

		assertThat(sentRequest().fromEmailAddress()).isEqualTo("=?UTF-8?Q?ODT=C3=9C_hocam?= <hocam@example.test>");
		assertThat(sentRequest().replyToAddresses()).isEmpty();
	}

	@Test
	void refusesToStartWithAReplyToThatIsNoAddress() {
		assertThatThrownBy(() -> new MailService(transport, "hocam@example.test", "hocam", "not an address",
				"https://hocam.example.test", Runnable::run, List.of(), preferences, tokens))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("MAIL_REPLY_TO");
	}

	@Test
	void anOptionalMailCarriesTheUnsubscribeLinkAndTheOneClickHeaders() {
		AppUser student = student();
		when(preferences.allowsEmail(student.getId(), NotificationCategory.MEETING_CHANGE)).thenReturn(true);
		MailService mailService = mailService(transport, "hocam@example.test", "https://hocam.example.test",
				Runnable::run, List.of());

		mailService.sendOptionalAfterCommit(student, NotificationCategory.MEETING_CHANGE, "Konu", "Metin");

		SendEmailRequest sent = sentRequest();
		String token = tokens.issue(student.getId());
		assertThat(sent.destination().toAddresses()).containsExactly("deniz@example.test");
		assertThat(sent.content().simple().body().text().data()).startsWith("Metin\n\n---\n")
				.contains("https://hocam.example.test/unsubscribe?token=" + token);
		assertThat(sent.content().simple().headers()).extracting(MessageHeader::name, MessageHeader::value)
				.containsExactlyInAnyOrder(
						tuple("List-Unsubscribe",
								"<https://hocam.example.test/api/email-center/unsubscribe?token=" + token + ">"),
						tuple("List-Unsubscribe-Post", "List-Unsubscribe=One-Click"));
	}

	@Test
	void anOptionalMailThePersonTurnedOffIsNotSentAndCountsAsDone() {
		AppUser student = student();
		when(preferences.allowsEmail(student.getId(), NotificationCategory.MESSAGE)).thenReturn(false);
		MailService mailService = mailService(transport, "hocam@example.test", "https://hocam.example.test",
				Runnable::run, List.of());

		mailService.sendOptionalAfterCommit(student, NotificationCategory.MESSAGE, "Konu", "Metin");
		assertThat(mailService.sendOptionalNow(student, NotificationCategory.MESSAGE, "Konu", "Metin")).isTrue();
		assertThat(mailService.wanted(student, NotificationCategory.MESSAGE)).isFalse();

		verify(sesClient, never()).sendEmail(any(SendEmailRequest.class));
	}

	@Test
	void anOptionalMailSaysWhenItCouldNotBeSent() {
		AppUser student = student();
		when(preferences.allowsEmail(student.getId(), NotificationCategory.MEETING_REMINDER)).thenReturn(true);
		when(sesClient.sendEmail(any(SendEmailRequest.class)))
				.thenThrow(SesV2Exception.builder().message("Throttling").build());
		MailService mailService = mailService(transport, "hocam@example.test", "https://hocam.example.test",
				Runnable::run, List.of());

		assertThat(mailService.sendOptionalNow(student, NotificationCategory.MEETING_REMINDER, "Konu", "Metin"))
				.isFalse();
		assertThat(mailService(transport, "", "https://hocam.example.test", Runnable::run, List.of())
				.sendOptionalNow(student, NotificationCategory.MEETING_REMINDER, "Konu", "Metin")).isFalse();
	}

	@Test
	void anOptionalMailToAnAccountWithoutAnAddressIsDoneRatherThanRetried() {
		AppUser student = student();
		student.setEmail(" ");
		MailService mailService = mailService(transport, "hocam@example.test", "https://hocam.example.test",
				Runnable::run, List.of());

		assertThat(mailService.sendOptionalNow(student, NotificationCategory.MESSAGE, "Konu", "Metin")).isTrue();
		mailService.sendOptionalAfterCommit(student, NotificationCategory.MESSAGE, "Konu", "Metin");

		verify(sesClient, never()).sendEmail(any(SendEmailRequest.class));
	}

	private MailService mailService(MailTransport mailTransport, String from, String publicUrl, Executor executor,
			List<String> skippedDomains) {
		return new MailService(mailTransport, from, "", "", publicUrl, executor, skippedDomains, preferences, tokens);
	}

	private SendEmailRequest sentRequest() {
		ArgumentCaptor<SendEmailRequest> captor = ArgumentCaptor.forClass(SendEmailRequest.class);
		verify(sesClient, atLeastOnce()).sendEmail(captor.capture());
		return captor.getValue();
	}

	private static AppUser student() {
		AppUser student = new AppUser();
		student.setId(UUID.randomUUID());
		student.setEmail("deniz@example.test");
		student.setPreferredLanguage(AppLanguage.TR);
		return student;
	}
}
