package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.DocumentKind;
import com.dps.teknokent.dto.responses.StoredDocumentResponse;
import com.dps.teknokent.service.DocumentService;

@WebMvcTest(DocumentController.class)
@Import(SecurityConfig.class)
class DocumentControllerTest {

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private DocumentService documentService;

	@Test
	void requiresAuthentication() throws Exception {
		mockMvc.perform(multipart("/api/documents")
				.file(pdf())
				.param("kind", "cv"))
				.andExpect(status().isUnauthorized());
	}

	// A login that is no account never stores a file as the person the request names.
	@Test
	void neverStoresADocumentForTheUserARequestWithoutAnAccountSessionNames() throws Exception {
		mockMvc.perform(multipart("/api/documents")
				.file(pdf())
				.param("kind", "cv")
				.param("userId", "00000000-0000-0000-0000-000000000811")
				.with(user("test-user")))
				.andExpect(status().isUnauthorized());

		verifyNoInteractions(documentService);
	}

	@Test
	void requiresAuthenticationToList() throws Exception {
		mockMvc.perform(get("/api/documents"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void neverListsTheDocumentsOfTheUserARequestWithoutAnAccountSessionNames() throws Exception {
		mockMvc.perform(get("/api/documents")
				.param("userId", "00000000-0000-0000-0000-000000000811")
				.with(user("test-user")))
				.andExpect(status().isUnauthorized());

		verifyNoInteractions(documentService);
	}

	@Test
	void storesADocumentForTheSignedInUserWhateverUserIdIsSent() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000003");
		UUID someoneElse = UUID.fromString("00000000-0000-0000-0000-000000000999");
		UUID meetingId = UUID.fromString("00000000-0000-0000-0000-000000000611");
		when(documentService.storeForUser(eq(signedIn), eq("meeting-file"), any(), eq(meetingId)))
				.thenReturn(new StoredDocumentResponse(
						UUID.fromString("00000000-0000-0000-0000-000000000912"),
						signedIn,
						null,
						DocumentKind.MEETING_FILE,
						"cv.pdf",
						"application/pdf",
						12,
						Instant.parse("2026-08-28T12:00:00Z")));

		mockMvc.perform(multipart("/api/documents")
				.file(pdf())
				.param("kind", "meeting-file")
				.param("userId", someoneElse.toString())
				.param("meetingId", meetingId.toString())
				.with(signedInAs(signedIn)))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.userId").value(signedIn.toString()));

		verify(documentService).storeForUser(eq(signedIn), eq("meeting-file"), any(), eq(meetingId));
	}

	@Test
	void listsTheSignedInUsersDocumentsWhateverUserIdIsSent() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000003");

		mockMvc.perform(get("/api/documents")
				.param("userId", "00000000-0000-0000-0000-000000000999")
				.with(signedInAs(signedIn)))
				.andExpect(status().isOk());

		verify(documentService).listForUser(signedIn);
	}

	private static MockMultipartFile pdf() {
		return new MockMultipartFile("file", "cv.pdf", "application/pdf", "%PDF-1.4".getBytes(UTF_8));
	}
}
