package com.dps.teknokent.service;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import com.dps.teknokent.domain.OutgoingMail;
import com.dps.teknokent.util.EmailDomains;

import jakarta.mail.internet.InternetAddress;
import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.Body;
import software.amazon.awssdk.services.sesv2.model.Content;
import software.amazon.awssdk.services.sesv2.model.Destination;
import software.amazon.awssdk.services.sesv2.model.EmailContent;
import software.amazon.awssdk.services.sesv2.model.Message;
import software.amazon.awssdk.services.sesv2.model.MessageHeader;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;

/** Amazon SES; a bounce reported later is not seen here. */
@Slf4j
public class SesMailTransport implements MailTransport {

	private final SesV2Client sesClient;

	public SesMailTransport(SesV2Client sesClient) {
		this.sesClient = sesClient;
	}

	@Override
	public boolean send(OutgoingMail mail) {
		Message.Builder message = Message.builder()
				.subject(utf8(mail.subject()))
				.body(Body.builder().text(utf8(mail.body())).build());
		List<MessageHeader> headers = mail.headers().entrySet().stream()
				.map(header -> MessageHeader.builder().name(header.getKey()).value(header.getValue()).build())
				.toList();
		if (!headers.isEmpty()) {
			message.headers(headers);
		}
		SendEmailRequest.Builder request = SendEmailRequest.builder()
				.fromEmailAddress(sender(mail))
				.destination(Destination.builder().toAddresses(mail.to().trim()).build())
				.content(EmailContent.builder().simple(message.build()).build());
		if (mail.replyTo() != null) {
			request.replyToAddresses(mail.replyTo());
		}
		try {
			sesClient.sendEmail(request.build());
			return true;
		} catch (SdkException e) {
			// No address in the log (KVKK); the domain is enough to see a pattern.
			log.warn("Email to an address at {} could not be sent: {}", EmailDomains.domainOf(mail.to()),
					e.getMessage());
			return false;
		}
	}

	/**
	 * "name <address>", with a name outside ASCII encoded as RFC 2047 asks. SES checks its sending rights (and an IAM
	 * From condition) against the address part only.
	 */
	static String sender(OutgoingMail mail) {
		if (mail.fromName().isBlank()) {
			return mail.fromAddress();
		}
		try {
			return new InternetAddress(mail.fromAddress(), mail.fromName(), StandardCharsets.UTF_8.name()).toString();
		} catch (UnsupportedEncodingException impossible) {
			// Every Java runtime has UTF-8.
			throw new IllegalStateException(impossible);
		}
	}

	private static Content utf8(String value) {
		return Content.builder().data(value).charset(StandardCharsets.UTF_8.name()).build();
	}
}
