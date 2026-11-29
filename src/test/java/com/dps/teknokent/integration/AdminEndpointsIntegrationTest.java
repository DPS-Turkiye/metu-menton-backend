package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.security.AppUserPrincipal;

/**
 * The browser reaches every /api/admin path with the caller's own session, so each one must refuse a signed-in
 * caller who is not an admin, whatever admin the request names.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminEndpointsIntegrationTest {

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private ProgramRepository programRepository;
	@Autowired
	private ProgramCoordinatorRepository programCoordinatorRepository;
	@Autowired
	private ProgramStartupRepository programStartupRepository;
	@Autowired
	private ProgramMentorRepository programMentorRepository;

	private AppUser admin;
	private AppUser coordinator;
	private AppUser mentor;
	private AppUser pendingAdmin;
	private Program program;
	private Program otherProgram;
	private Organization team;

	@BeforeEach
	void setUp() {
		admin = user("Yönetici", UserRole.ADMIN, UserAccountStatus.APPROVED);
		coordinator = user("Koordinatör", UserRole.COORDINATOR, UserAccountStatus.APPROVED);
		mentor = user("Mentor", UserRole.MENTOR, UserAccountStatus.APPROVED);
		pendingAdmin = user("Bekleyen Yönetici", UserRole.ADMIN, UserAccountStatus.PENDING);
		program = program("Kuluçka 2026");
		otherProgram = program("Ön Kuluçka 2026");
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(program.getId());
		link.setUserId(coordinator.getId());
		link.setAddedBy(admin.getId());
		link.setCreatedAt(Instant.now());
		programCoordinatorRepository.saveAndFlush(link);
		Organization organization = new Organization();
		organization.setName("Döngü");
		team = organizationRepository.saveAndFlush(organization);
		ProgramStartup startup = new ProgramStartup();
		startup.setId(UUID.randomUUID());
		startup.setProgramId(program.getId());
		startup.setOrganizationId(team.getId());
		startup.setCreatedAt(Instant.now());
		programStartupRepository.saveAndFlush(startup);
	}

	@Test
	void aSignedInCoordinatorMentorOrUnapprovedAdminIsRefusedEverywhereEvenNamingTheAdmin() throws Exception {
		for (AppUser caller : List.of(coordinator, mentor, pendingAdmin)) {
			for (MockHttpServletRequestBuilder call : adminCalls()) {
				mockMvc.perform(call.with(authentication(signedIn(caller))))
						.andExpect(status().isForbidden());
			}
		}

		assertThat(userRepository.findById(coordinator.getId()).orElseThrow().getStatus())
				.isEqualTo(UserAccountStatus.APPROVED);
		assertThat(userRepository.findByEmailIgnoreCase("yeni@admin.test")).isEmpty();
		assertThat(programMentorRepository.findByProgramIdAndMentorId(program.getId(), mentor.getId())).isEmpty();
		assertThat(programStartupRepository.findByProgramIdAndOrganizationId(otherProgram.getId(), team.getId()))
				.isEmpty();
		assertThat(programStartupRepository.findByProgramIdAndOrganizationId(program.getId(), team.getId()))
				.isPresent();
		assertThat(userRepository.findById(mentor.getId()).orElseThrow().getStatus())
				.isEqualTo(UserAccountStatus.APPROVED);
	}

	@Test
	void theSignedInAdminReadsWithoutNamingThemselves() throws Exception {
		for (String path : List.of("/api/admin/overview", "/api/admin/interventions",
				"/api/admin/platform-feedback")) {
			mockMvc.perform(get(path).with(authentication(signedIn(admin)))).andExpect(status().isOk());
		}
	}

	/**
	 * Every admin endpoint of this edition, each naming the real admin as its actor, which the session ignores. The
	 * ODTÜ ones (/api/admin/academics, /api/admin/students) check the same AdminAccess in their service tests.
	 */
	private List<MockHttpServletRequestBuilder> adminCalls() {
		String actorId = admin.getId().toString();
		UUID unknown = UUID.randomUUID();
		return List.of(
				get("/api/admin/overview").param("actorId", actorId),
				get("/api/admin/coordinators/candidate").param("email", "yeni@admin.test").param("actorId", actorId),
				get("/api/admin/coordinators/search").param("q", "koo").param("actorId", actorId),
				json(post("/api/admin/coordinators"),
						"{\"actorId\":\"" + actorId + "\",\"fullName\":\"Yeni\",\"email\":\"yeni@admin.test\"}"),
				json(put("/api/admin/coordinators/{id}/access", coordinator.getId()),
						"{\"actorId\":\"" + actorId + "\",\"active\":false}"),
				post("/api/admin/coordinators/{id}/password-setup", coordinator.getId()).param("actorId", actorId),
				get("/api/admin/interventions").param("actorId", actorId),
				json(post("/api/admin/interventions"), "{\"actorId\":\"" + actorId + "\",\"mentorshipId\":\""
						+ unknown + "\",\"action\":\"Ara\",\"note\":\"\"}"),
				json(put("/api/admin/interventions/{id}/resolve", unknown), "{\"actorId\":\"" + actorId + "\"}"),
				post("/api/admin/programs/{p}/mentors/{m}", program.getId(), mentor.getId()).param("actorId", actorId),
				post("/api/admin/programs/{p}/mentors/{m}/remove", program.getId(), mentor.getId())
						.param("actorId", actorId),
				post("/api/admin/programs/{p}/startups/{o}", otherProgram.getId(), team.getId())
						.param("actorId", actorId),
				json(post("/api/admin/programs/{p}/startups/{o}/move", otherProgram.getId(), team.getId())
						.param("actorId", actorId), "{\"fromProgramId\":\"" + program.getId() + "\"}"),
				get("/api/admin/platform-feedback").param("actorId", actorId),
				patch("/api/admin/platform-feedback/{id}/read", unknown).param("actorId", actorId),
				json(post("/api/admin/users/{id}/delete", mentor.getId()),
						"{\"confirmEmail\":\"" + mentor.getEmail() + "\"}"));
	}

	private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder call, String body) {
		return call.contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private AppUser user(String name, UserRole role, UserAccountStatus status) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@admin.test");
		user.setRole(role);
		user.setStatus(status);
		return userRepository.saveAndFlush(user);
	}

	private Program program(String name) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName(name);
		created.setCreatedBy(admin.getId());
		created.setCreatedAt(Instant.now());
		created.setStatus(ProgramStatus.ACTIVE);
		return programRepository.saveAndFlush(created);
	}

	private static UsernamePasswordAuthenticationToken signedIn(AppUser user) {
		return new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "admin-test-uid"), null,
				List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name())));
	}
}
