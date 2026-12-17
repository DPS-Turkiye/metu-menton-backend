package com.dps.teknokent.controller;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.service.MailUnsubscribeService;

@WebMvcTest(EmailCenterController.class)
@Import(SecurityConfig.class)
class EmailCenterControllerTest {

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private MailUnsubscribeService unsubscribeService;

	@Test
	void aMailClientsOneClickPostWorksSignedOut() throws Exception {
		mockMvc.perform(post("/api/email-center/unsubscribe").queryParam("token", "the-token")
				.contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.content("List-Unsubscribe=One-Click"))
				.andExpect(status().isNoContent());

		verify(unsubscribeService).unsubscribe("the-token");
	}

	@Test
	void aTokenThatIsNotOneIsABadRequest() throws Exception {
		doThrow(new InvalidRequestException("Bu bağlantı geçerli değil.")).when(unsubscribeService)
				.unsubscribe("made-up");

		mockMvc.perform(post("/api/email-center/unsubscribe").queryParam("token", "made-up"))
				.andExpect(status().isBadRequest());
	}

	@Test
	void openingTheLinkChangesNothing() throws Exception {
		mockMvc.perform(get("/api/email-center/unsubscribe").queryParam("token", "the-token"))
				.andExpect(status().isMethodNotAllowed());
	}
}
