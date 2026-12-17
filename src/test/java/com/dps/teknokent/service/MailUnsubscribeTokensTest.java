package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class MailUnsubscribeTokensTest {

	private static final UUID STUDENT = UUID.fromString("20000000-0000-0000-0000-000000000001");
	private static final UUID OTHER = UUID.fromString("20000000-0000-0000-0000-000000000002");

	private final MailUnsubscribeTokens tokens = new MailUnsubscribeTokens("test-secret");

	@Test
	void aTokenNamesTheAccountItWasIssuedFor() {
		String token = tokens.issue(STUDENT);

		assertThat(token).startsWith(STUDENT + ".");
		assertThat(tokens.verify(token)).contains(STUDENT);
	}

	@Test
	void aTokenCannotBeMovedToAnotherAccount() {
		String token = tokens.issue(STUDENT);
		String signature = token.substring(token.indexOf('.') + 1);

		assertThat(tokens.verify(OTHER + "." + signature)).isEmpty();
	}

	@Test
	void aTokenSignedWithAnotherSecretIsNotOne() {
		String token = new MailUnsubscribeTokens("another-secret").issue(STUDENT);

		assertThat(tokens.verify(token)).isEmpty();
	}

	@Test
	void anythingElseIsNotAToken() {
		String token = tokens.issue(STUDENT);

		assertThat(tokens.verify(null)).isEmpty();
		assertThat(tokens.verify("")).isEmpty();
		assertThat(tokens.verify(STUDENT.toString())).isEmpty();
		assertThat(tokens.verify("not-a-uuid." + token.substring(token.indexOf('.') + 1))).isEmpty();
		assertThat(tokens.verify(STUDENT + ".%%%")).isEmpty();
		assertThat(tokens.verify(token + "x".repeat(100))).isEmpty();
		assertThat(tokens.verify(token.substring(0, token.length() - 2))).isEmpty();
		// UUID.fromString reads "2-0-0-0-1" as a UUID too; only the form issue() writes counts.
		assertThat(tokens.verify("2-0-0-0-1" + token.substring(token.indexOf('.')))).isEmpty();
	}

	@Test
	void withoutASecretTokensStillWorkUntilTheApplicationRestarts() {
		MailUnsubscribeTokens unconfigured = new MailUnsubscribeTokens(" ");

		assertThat(unconfigured.verify(unconfigured.issue(STUDENT))).contains(STUDENT);
		assertThat(new MailUnsubscribeTokens(" ").verify(unconfigured.issue(STUDENT))).isEmpty();
	}
}
