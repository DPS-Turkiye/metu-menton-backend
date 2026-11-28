package com.dps.teknokent.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = { "springdoc.api-docs.enabled=true", "springdoc.api-docs.path=/api/v3/api-docs" })
@AutoConfigureMockMvc
class SwaggerConfigTest {

	@Autowired
	private MockMvc mockMvc;

	@Test
	void theApiMapOffersTheSessionCookieAndAFirebaseBearerTokenAndNoBasicLogin() throws Exception {
		mockMvc.perform(get("/api/v3/api-docs"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.components.securitySchemes.sessionCookie.type").value("apiKey"))
				.andExpect(jsonPath("$.components.securitySchemes.sessionCookie.in").value("cookie"))
				.andExpect(jsonPath("$.components.securitySchemes.sessionCookie.name").value("__Host-menton_session"))
				.andExpect(jsonPath("$.components.securitySchemes.firebaseBearer.type").value("http"))
				.andExpect(jsonPath("$.components.securitySchemes.firebaseBearer.scheme").value("bearer"))
				.andExpect(jsonPath("$.components.securitySchemes.basicAuth").doesNotExist())
				.andExpect(jsonPath("$.security[0].sessionCookie").isArray())
				.andExpect(jsonPath("$.security[1].firebaseBearer").isArray());
	}
}
