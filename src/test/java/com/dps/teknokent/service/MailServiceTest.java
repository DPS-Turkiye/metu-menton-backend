package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;
import software.amazon.awssdk.services.sesv2.model.SesV2Exception;

class MailServiceTest {

	private final SesV2Client sesClient = mock(SesV2Client.class);
	private final MailTransport transport = new SesMailTransport(sesClient);

	@Test
	void sendsFromTheConfiguredAddress() {
		MailService mailService = new MailService(transport, "noreply@menton.com.tr", "https://menton.com.tr",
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
		MailService mailService = new MailService(transport, "noreply@menton.com.tr", "https://menton.com.tr",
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
		MailService mailService = new MailService(transport, "noreply@menton.com.tr", "https://menton.com.tr",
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
		MailService mailService = new MailService(transport, "", "https://menton.com.tr", Runnable::run, List.of());

		mailService.sendAfterCommit("mentor@tekno.com", "Konu", "Metin");

		verify(sesClient, never()).sendEmail(any(SendEmailRequest.class));
	}

	@Test
	void sendsNothingWithoutARecipient() {
		MailService mailService = new MailService(transport, "noreply@menton.com.tr", "https://menton.com.tr",
				Runnable::run, List.of());

		mailService.sendAfterCommit(" ", "Konu", "Metin");

		verify(sesClient, never()).sendEmail(any(SendEmailRequest.class));
	}

	@Test
	void keepsGoingWhenSesRejectsTheEmail() {
		MailService mailService = new MailService(transport, "noreply@menton.com.tr", "https://menton.com.tr",
				Runnable::run, List.of());
		when(sesClient.sendEmail(any(SendEmailRequest.class)))
				.thenThrow(SesV2Exception.builder().message("Email address is not verified.").build());

		assertThatCode(() -> mailService.sendAfterCommit("mentor@tekno.com", "Konu", "Metin"))
				.doesNotThrowAnyException();
	}

	@Test
	void sendNowSaysWhetherSesAcceptedTheEmail() {
		MailService mailService = new MailService(transport, "noreply@menton.com.tr", "https://menton.com.tr",
				Runnable::run, List.of());
		assertThat(mailService.sendNow("lead@team.co", "Konu", "Metin")).isTrue();

		when(sesClient.sendEmail(any(SendEmailRequest.class)))
				.thenThrow(SesV2Exception.builder().message("Email address is not verified.").build());
		assertThat(mailService.sendNow("lead@team.co", "Konu", "Metin")).isFalse();
		assertThat(new MailService(transport, "", "https://menton.com.tr", Runnable::run, List.of()).sendNow(
				"lead@team.co",
				"Konu", "Metin"))
				.isFalse();
	}

	@Test
	void buildsLinksWithoutADoubleSlash() {
		MailService mailService = new MailService(transport, "", "https://menton.com.tr/", Runnable::run, List.of());

		assertThat(mailService.link("/mentor-dashboard")).isEqualTo("https://menton.com.tr/mentor-dashboard");
	}

	@Test
	void sendsNothingWhenMailIsSwitchedOff() {
		MailService mailService = new MailService(new DisabledMailTransport(), "noreply@example.test",
				"https://menton.example.test", Runnable::run, List.of());

		assertThat(mailService.isConfigured()).isFalse();
		assertThat(mailService.sendNow("student@example.test", "Konu", "Metin")).isFalse();
		assertThatCode(() -> mailService.sendAfterCommit("student@example.test", "Konu", "Metin"))
				.doesNotThrowAnyException();
	}

	@Test
	void theLogTransportWorksWithoutASenderAddress() {
		MailService mailService = new MailService(new LogMailTransport(), "", "https://menton.example.test",
				Runnable::run, List.of());

		assertThat(mailService.isConfigured()).isTrue();
		assertThat(mailService.sendNow("student@example.test", "Konu", "Metin")).isTrue();
	}

	@Test
	void neverMailsASkippedDomainAndSaysItIsDone() {
		MailService mailService = new MailService(transport, "noreply@menton.com.tr", "https://menton.com.tr",
				Runnable::run, List.of(" Hocam-Test.metu.edu.tr ", ""));

		assertThat(mailService.reaches("ogrenci@hocam-test.metu.edu.tr")).isFalse();
		assertThat(mailService.sendNow("ogrenci@HOCAM-TEST.metu.edu.tr", "Konu", "Metin")).isTrue();
		verify(sesClient, never()).sendEmail(any(SendEmailRequest.class));

		assertThat(mailService.reaches("ogrenci@metu.edu.tr")).isTrue();
		assertThat(mailService.reaches(" ")).isFalse();
	}
}
