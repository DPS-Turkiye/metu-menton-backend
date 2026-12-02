package com.dps.teknokent.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * A real server, because Tomcat parses Accept-Language itself; MockMvc never reaches that code.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TomcatConfigTest {

	private static final String SITE_ORIGIN = "http://localhost:3000";

	/** Fifteen entries, as a browser set to a handful of languages and their regional variants sends them. */
	private static final String MANY_LANGUAGES = "tr-TR,tr;q=0.9,en-US;q=0.8,en;q=0.7,de-DE;q=0.6,de;q=0.6,"
			+ "fr-FR;q=0.5,fr;q=0.5,es-ES;q=0.4,es;q=0.4,it;q=0.3,ru;q=0.3,ar;q=0.2,fa;q=0.2,az;q=0.1";

	@Value("${local.server.port}")
	private int port;

	@Test
	void aBrowserListingManyLanguagesStillGetsTheCorsAnswer() throws Exception {
		HttpResponse<String> response;
		try (HttpClient client = HttpClient.newHttpClient()) {
			response = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/health"))
					.header("Origin", SITE_ORIGIN)
					.header("Accept-Language", MANY_LANGUAGES)
					.GET()
					.build(), HttpResponse.BodyHandlers.ofString());
		}

		// 503 is the health check itself reporting a missing Redis in tests; the request got through either way.
		assertThat(response.statusCode()).isIn(200, 503);
		assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).hasValue(SITE_ORIGIN);
	}
}
