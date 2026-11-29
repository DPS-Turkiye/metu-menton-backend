package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.DecideAccountStatusRequest;
import com.dps.teknokent.dto.responses.AccountDecisionResponse;
import com.dps.teknokent.dto.responses.PersonSummaryResponse;
import com.dps.teknokent.dto.responses.TeamHistoryResponse;
import com.dps.teknokent.dto.responses.UserProfileResponse;
import com.dps.teknokent.dto.responses.UserResponse;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.security.AppUserPrincipal;
import com.dps.teknokent.service.AppUserService;
import com.dps.teknokent.service.PersonPhotoService;
import com.dps.teknokent.service.PersonSummaryService;
import com.dps.teknokent.service.TeamMembershipService;
import com.dps.teknokent.util.AvatarImages;

@WebMvcTest(AppUserController.class)
@Import(SecurityConfig.class)
class AppUserControllerTest {

	private static final UUID ADMIN_ID = UUID.fromString("00000000-0000-0000-0000-0000000000ad");

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private AppUserService appUserService;

	@MockitoBean
	private TeamMembershipService teamMembershipService;

	@MockitoBean
	private PersonSummaryService personSummaryService;

	@MockitoBean
	private PersonPhotoService personPhotoService;

	@Test
	void requiresAuthenticationForUsersList() throws Exception {
		mockMvc.perform(get("/api/users"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void returnsUsersFilteredByRole() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000001");

		when(appUserService.findAll(ADMIN_ID, UserRole.MENTOR, null)).thenReturn(List.of(new UserResponse(
				userId,
				"mentor@teknokent.demo",
				"Dr. Kemal Arslan",
				UserRole.MENTOR,
				UserAccountStatus.APPROVED,
				organizationId,
				"Teknokent",
				"Ürün & Araştırma Direktörü",
				null,
				false)));

		mockMvc.perform(get("/api/users").param("role", "MENTOR").with(signedInAs(ADMIN_ID)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value(userId.toString()))
				.andExpect(jsonPath("$[0].email").value("mentor@teknokent.demo"))
				.andExpect(jsonPath("$[0].role").value("MENTOR"));
	}

	@Test
	void returnsUserById() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000102");
		UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000002");

		when(appUserService.findById(ADMIN_ID, userId)).thenReturn(new UserResponse(
				userId,
				"mentee@teknokent.demo",
				"Elif Demir",
				UserRole.MENTEE,
				UserAccountStatus.APPROVED,
				organizationId,
				"Teknokent",
				"Product Designer",
				null,
				false));

		mockMvc.perform(get("/api/users/{id}", userId).with(signedInAs(ADMIN_ID)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.id").value(userId.toString()))
				.andExpect(jsonPath("$.fullName").value("Elif Demir"))
				.andExpect(jsonPath("$.role").value("MENTEE"));
	}

	@Test
	void returnsUsersWithoutRoleFilter() throws Exception {
		UUID firstUserId = UUID.fromString("00000000-0000-0000-0000-000000000103");
		UUID secondUserId = UUID.fromString("00000000-0000-0000-0000-000000000104");

		when(appUserService.findAll(eq(ADMIN_ID), isNull(), isNull())).thenReturn(List.of(
				new UserResponse(
						firstUserId,
						"admin@teknokent.demo",
						"Admin User",
						UserRole.ADMIN,
						UserAccountStatus.APPROVED,
						null,
						null,
						"Platform Admin",
						null,
						false),
				new UserResponse(
						secondUserId,
						"mentor@teknokent.demo",
						"Mentor User",
						UserRole.MENTOR,
						UserAccountStatus.APPROVED,
						null,
						null,
						"Mentor",
						null,
						false)));

		mockMvc.perform(get("/api/users").with(signedInAs(ADMIN_ID)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].email").value("admin@teknokent.demo"))
				.andExpect(jsonPath("$[1].role").value("MENTOR"));
	}

	@Test
	void requiresAuthenticationToDecideStatus() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000811");

		mockMvc.perform(patch("/api/users/{id}/status", userId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "actorId": "00000000-0000-0000-0000-000000000001",
						  "status": "APPROVED"
						}
						"""))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void decidesAccountStatus() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000811");
		UUID organizationId = UUID.fromString("10000000-0000-0000-0000-000000000011");
		UUID adminId = UUID.fromString("00000000-0000-0000-0000-000000000001");

		when(appUserService.decideStatus(eq(userId), any(DecideAccountStatusRequest.class)))
				.thenReturn(new AccountDecisionResponse(
						new UserResponse(
								userId,
								"ayse@startup.com",
								"Ayşe Demir",
								UserRole.MENTEE,
								UserAccountStatus.APPROVED,
								organizationId,
								"GreenLoop",
								"Kurucu",
								null,
								false),
						"ABCD2345"));

		mockMvc.perform(patch("/api/users/{id}/status", userId)
				.with(signedInAs(adminId))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "actorId": "%s",
						  "status": "APPROVED"
						}
						""".formatted(adminId)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.user.id").value(userId.toString()))
				.andExpect(jsonPath("$.user.status").value("APPROVED"))
				.andExpect(jsonPath("$.inviteCode").value("ABCD2345"));
	}

	// A signed-in caller is the actor, whatever actorId the body names, so a
	// non-admin cannot decide accounts by quoting an admin's id.
	@Test
	void decidesStatusAsTheSignedInCallerNotTheBodyActor() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000811");
		UUID callerId = UUID.fromString("00000000-0000-0000-0000-000000000822");
		UUID adminId = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UsernamePasswordAuthenticationToken caller = new UsernamePasswordAuthenticationToken(
				new AppUserPrincipal(callerId, "mentee@startup.com", UserRole.MENTEE, UserAccountStatus.APPROVED,
						"uid"),
				null, List.of());

		mockMvc.perform(patch("/api/users/{id}/status", userId)
				.with(authentication(caller))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "actorId": "%s",
						  "status": "APPROVED"
						}
						""".formatted(adminId)));

		verify(appUserService).decideStatus(eq(userId), argThat(request -> callerId.equals(request.actorId())));
	}

	@Test
	void revokesSignInsAsTheSignedInCallerNotTheBodyActor() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000811");
		UUID callerId = UUID.fromString("00000000-0000-0000-0000-000000000822");
		UUID adminId = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UsernamePasswordAuthenticationToken caller = new UsernamePasswordAuthenticationToken(
				new AppUserPrincipal(callerId, "mentee@startup.com", UserRole.MENTEE, UserAccountStatus.APPROVED,
						"uid"),
				null, List.of());

		mockMvc.perform(post("/api/users/{id}/sign-ins/revoke", userId)
				.with(authentication(caller))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{ "actorId": "%s" }
						""".formatted(adminId)));

		verify(appUserService).revokeSignIns(userId, callerId);
	}

	@Test
	void revokesSignInsForTheSignedInAdmin() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000811");
		UUID adminId = UUID.fromString("00000000-0000-0000-0000-000000000001");
		Instant revokedAt = Instant.parse("2026-10-23T15:00:00Z");
		when(appUserService.revokeSignIns(userId, adminId)).thenReturn(new UserResponse(
				userId, "ayse@startup.com", "Ayşe Demir", UserRole.MENTEE, UserAccountStatus.APPROVED,
				null, null, "Kurucu", revokedAt, false));

		mockMvc.perform(post("/api/users/{id}/sign-ins/revoke", userId)
				.with(signedInAs(adminId))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{ "actorId": "%s" }
						""".formatted(adminId)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.signInsRevokedAt").value("2026-10-23T15:00:00Z"));
	}

	@Test
	void returnsTheTeamHistoryForTheSignedInCaller() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000802");
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
		when(teamMembershipService.history(signedIn, userId))
				.thenReturn(new TeamHistoryResponse(userId, "Deniz Yıldız", List.of()));

		mockMvc.perform(get("/api/users/{id}/team-history", userId)
				.param("actorId", "00000000-0000-0000-0000-000000000999")
				.with(authentication(new UsernamePasswordAuthenticationToken(
						new AppUserPrincipal(signedIn, "coordinator@tnt", UserRole.COORDINATOR,
								UserAccountStatus.APPROVED, "uid"),
						null, List.of()))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.fullName").value("Deniz Yıldız"));
	}

	@Test
	void theAccountListIsOnlyForASignedInAccount() throws Exception {
		mockMvc.perform(get("/api/users").with(user("test-user")))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void theAccountListRefusesWhomTheServiceRefuses() throws Exception {
		UUID mentee = UUID.fromString("00000000-0000-0000-0000-0000000000e1");
		when(appUserService.findAll(eq(mentee), isNull(), isNull()))
				.thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Only an admin can list accounts"));

		mockMvc.perform(get("/api/users").with(signedInAs(mentee)))
				.andExpect(status().isForbidden());
	}

	@Test
	void aProfileIsOnlyForASignedInAccount() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000105");

		mockMvc.perform(get("/api/users/{id}/profile", userId).with(user("test-user")))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/users/{id}", userId).with(user("test-user")))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void returnsTheProfileForTheNamedActor() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000106");
		when(appUserService.findProfile(ADMIN_ID, userId)).thenReturn(new UserProfileResponse(
				userId, "Örnek Kişi", "kisi@example.test", null, null, null, null, List.of(), List.of()));

		mockMvc.perform(get("/api/users/{id}/profile", userId).with(signedInAs(ADMIN_ID)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.fullName").value("Örnek Kişi"));
	}

	@Test
	void anUnrelatedCallerGetsNotFound() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000107");
		UUID stranger = UUID.fromString("00000000-0000-0000-0000-0000000000e2");
		when(appUserService.findProfile(stranger, userId))
				.thenThrow(new ResourceNotFoundException("User not found: " + userId));
		when(appUserService.findById(stranger, userId))
				.thenThrow(new ResourceNotFoundException("User not found: " + userId));

		mockMvc.perform(get("/api/users/{id}/profile", userId).with(signedInAs(stranger)))
				.andExpect(status().isNotFound());
		mockMvc.perform(get("/api/users/{id}", userId).with(signedInAs(stranger)))
				.andExpect(status().isNotFound());
	}

	// A signed-in caller is the actor, whatever actorId the query names.
	@Test
	void aSignedInCallerReadsAsThemselves() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-0000000000e3");
		when(appUserService.findProfile(signedIn, signedIn)).thenReturn(new UserProfileResponse(
				signedIn, "Örnek Kişi", "kisi@example.test", null, null, null, null, List.of(), List.of()));

		mockMvc.perform(get("/api/users/{id}/profile", signedIn)
				.param("actorId", ADMIN_ID.toString())
				.with(authentication(new UsernamePasswordAuthenticationToken(
						new AppUserPrincipal(signedIn, "kisi@example.test", UserRole.MENTEE,
								UserAccountStatus.APPROVED, "uid"),
						null, List.of()))))
				.andExpect(status().isOk());
		verify(appUserService).findProfile(signedIn, signedIn);
	}

	@Test
	void summaryRequiresAuthentication() throws Exception {
		mockMvc.perform(get("/api/users/{id}/summary", UUID.randomUUID()))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void returnsTheSummaryForTheSignedInCallerNotTheRequestedActor() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000803");
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
		when(personSummaryService.summary(signedIn, userId)).thenReturn(new PersonSummaryResponse(userId,
				"Deniz Yıldız", "deniz@example.test", UserRole.MENTOR, UserAccountStatus.APPROVED, "Danışman",
				null, null, List.of(), null, null, null, List.of()));

		mockMvc.perform(get("/api/users/{id}/summary", userId)
				.param("actorId", "00000000-0000-0000-0000-000000000999")
				.with(authentication(new UsernamePasswordAuthenticationToken(
						new AppUserPrincipal(signedIn, "coordinator@tnt", UserRole.COORDINATOR,
								UserAccountStatus.APPROVED, "uid"),
						null, List.of()))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.fullName").value("Deniz Yıldız"));
	}

	@Test
	void summaryIsNotFoundWhenTheCallerMayNotSeeThePerson() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000804");
		UUID actorId = UUID.fromString("00000000-0000-0000-0000-0000000000c2");
		when(personSummaryService.summary(actorId, userId))
				.thenThrow(new ResourceNotFoundException("User not found: " + userId));

		mockMvc.perform(get("/api/users/{id}/summary", userId)
				.with(signedInAs(actorId)))
				.andExpect(status().isNotFound());
	}

	@Test
	void photoRequiresAuthentication() throws Exception {
		mockMvc.perform(get("/api/users/{id}/photo", UUID.randomUUID()))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void sendsThePhotoInlineToTheSignedInCaller() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000805");
		UUID actorId = UUID.fromString("00000000-0000-0000-0000-0000000000c3");
		byte[] photo = { (byte) 0x89, 'P', 'N', 'G' };
		when(personPhotoService.photo(actorId, userId)).thenReturn(new AvatarImages.Image(photo, AvatarImages.PNG));

		mockMvc.perform(get("/api/users/{id}/photo", userId)
				.with(signedInAs(actorId)))
				.andExpect(status().isOk())
				.andExpect(header().string("Content-Type", AvatarImages.PNG))
				.andExpect(header().string("Content-Disposition", "inline"))
				.andExpect(header().string("X-Content-Type-Options", "nosniff"))
				.andExpect(header().string("Cache-Control", "max-age=600, private"))
				.andExpect(content().bytes(photo));
	}

	@Test
	void thePhotoIsForTheSignedInCallerNotTheRequestedActor() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000806");
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-0000000000c4");
		when(personPhotoService.photo(signedIn, userId))
				.thenReturn(new AvatarImages.Image(new byte[] { 1 }, AvatarImages.JPEG));

		mockMvc.perform(get("/api/users/{id}/photo", userId)
				.param("actorId", "00000000-0000-0000-0000-000000000999")
				.with(authentication(new UsernamePasswordAuthenticationToken(
						new AppUserPrincipal(signedIn, "student@hocam-test.metu.edu.tr", UserRole.MENTEE,
								UserAccountStatus.APPROVED, "uid"),
						null, List.of()))))
				.andExpect(status().isOk());
		verify(personPhotoService).photo(signedIn, userId);
	}

	@Test
	void aPhotoTheCallerMayNotSeeIsNotFound() throws Exception {
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000807");
		UUID actorId = UUID.fromString("00000000-0000-0000-0000-0000000000c5");
		when(personPhotoService.photo(actorId, userId))
				.thenThrow(new ResourceNotFoundException("Photo not found: " + userId));

		mockMvc.perform(get("/api/users/{id}/photo", userId)
				.with(signedInAs(actorId)))
				.andExpect(status().isNotFound());
	}

	// The browser calls the API directly and sends no actorId; the caller comes from the session.
	@Test
	void savesTheirOwnProfileWithoutAnActorIdInTheBody() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-0000000000e4");

		mockMvc.perform(put("/api/users/{id}/profile", signedIn)
				.with(signedInAs(signedIn))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{ "fullName": "Ayşe Demir", "jobTitle": "Kurucu" }
						"""))
				.andExpect(status().isOk());

		verify(appUserService).updateProfile(eq(signedIn),
				argThat(request -> signedIn.equals(request.actorId()) && "Ayşe Demir".equals(request.fullName())));
	}

	@Test
	void passesTheSignedInCallerWhenSavingSomeoneElsesProfile() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-0000000000e4");
		UUID someoneElse = UUID.fromString("00000000-0000-0000-0000-0000000000e5");

		mockMvc.perform(put("/api/users/{id}/profile", someoneElse)
				.with(signedInAs(signedIn))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{ "fullName": "Başka Biri" }
						"""))
				.andExpect(status().isOk());

		verify(appUserService).updateProfile(eq(someoneElse), argThat(request -> signedIn.equals(request.actorId())));
	}

	@Test
	void requiresAuthenticationToSaveAProfile() throws Exception {
		mockMvc.perform(put("/api/users/{id}/profile", ADMIN_ID)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{ "fullName": "Ayşe Demir" }
						"""))
				.andExpect(status().isUnauthorized());

		verifyNoInteractions(appUserService);
	}
}
