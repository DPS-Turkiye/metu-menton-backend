package com.dps.teknokent.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.dto.responses.InstitutionLoginStartResponse;
import com.dps.teknokent.security.SessionTokenService;
import com.dps.teknokent.service.InstitutionLoginService;

import jakarta.servlet.http.Cookie;

@WebMvcTest(InstitutionLoginController.class)
@Import(SecurityConfig.class)
// These endpoints belong to the ODTÜ deployment; the Teknokent default answers them with a 404.
@TestPropertySource(properties = "app.edition=ODTU")
class InstitutionLoginControllerTest {

	private static final String CALLBACK = "{\"state\":\"s1\",\"params\":{\"persona\":\"dev-ogrenci-1\"}}";

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private InstitutionLoginService institutionLoginService;

	private static Cookie boundTo(String value) {
		return new Cookie(InstitutionLoginController.BINDING_COOKIE, value);
	}

	// The browser signs in through the institution before anyone is signed in.
	@Test
	void startHandsBackWhereToGoAndBindsTheLoginToThisBrowser() throws Exception {
		when(institutionLoginService.start("odtu"))
				.thenReturn(new InstitutionLoginStartResponse("/login/odtu/dev?state=s1", "s1"));

		String cookie = mockMvc.perform(post("/api/auth/institution/odtu/start"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.redirectUrl").value("/login/odtu/dev?state=s1"))
				.andExpect(jsonPath("$.state").value("s1"))
				.andReturn().getResponse().getHeader("Set-Cookie");

		assertThat(cookie).startsWith(InstitutionLoginController.BINDING_COOKIE + "=odtu|s1;")
				.contains("HttpOnly", "Secure", "SameSite=Lax", "Path=/", "Max-Age=600");
	}

	@Test
	void theBrowserThatStartedTheLoginTradesTheCallbackForACustomTokenOnce() throws Exception {
		when(institutionLoginService.complete("odtu", "s1", Map.of("persona", "dev-ogrenci-1"))).thenReturn("c1");
		when(institutionLoginService.exchange("c1")).thenReturn("custom-token");

		List<String> cookies = mockMvc.perform(post("/api/auth/institution/odtu/complete")
				.cookie(boundTo("odtu|s1"))
				.contentType(MediaType.APPLICATION_JSON).content(CALLBACK))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.customToken").value("custom-token"))
				.andExpect(jsonPath("$.code").doesNotExist())
				.andReturn().getResponse().getHeaders("Set-Cookie");

		assertThat(cookies).anySatisfy(c -> assertThat(c)
				.startsWith(InstitutionLoginController.BINDING_COOKIE + "=;").contains("Max-Age=0"));
		assertThat(cookies).anySatisfy(c -> assertThat(c)
				.startsWith(SessionTokenService.COOKIE_NAME + "=;").contains("Max-Age=0"));
	}

	// A callback link from someone else's login must not sign this visitor into that account.
	@Test
	void aCallbackFromAnotherBrowsersLoginIsRefused() throws Exception {
		for (Cookie bound : new Cookie[] { null, boundTo("odtu|another-state"), boundTo("other|s1") }) {
			var call = post("/api/auth/institution/odtu/complete")
					.contentType(MediaType.APPLICATION_JSON).content(CALLBACK);
			if (bound != null) {
				call.cookie(bound);
			}
			mockMvc.perform(call)
					.andExpect(status().isBadRequest());
		}
		verifyNoInteractions(institutionLoginService);
	}

	@Test
	void theCallbackNeedsItsState() throws Exception {
		mockMvc.perform(post("/api/auth/institution/odtu/complete").cookie(boundTo("odtu|s1"))
				.contentType(MediaType.APPLICATION_JSON).content("{\"params\":{\"persona\":\"dev-ogrenci-1\"}}"))
				.andExpect(status().isBadRequest());
		verifyNoInteractions(institutionLoginService);
	}

	// The login page asks this before anyone is signed in, to show only the buttons that work; ids only.
	@Test
	void namesTheLoginsThatAreOnToASignedOutVisitor() throws Exception {
		when(institutionLoginService.enabledProviders()).thenReturn(List.of("odtu-cas"));

		mockMvc.perform(get("/api/auth/institution/providers"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.providers.length()").value(1))
				.andExpect(jsonPath("$.providers[0]").value("odtu-cas"));
	}

	@Test
	void thePersonaListDoesNotExistWhenTheStubIsOff() throws Exception {
		mockMvc.perform(get("/api/auth/institution/odtu/dev-personas"))
				.andExpect(status().isNotFound());
	}
}
