package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.StartupFundingStage;
import com.dps.teknokent.domain.StartupProgramLevel;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateOrganizationRequest;
import com.dps.teknokent.dto.requests.UpdateOrganizationRequest;
import com.dps.teknokent.dto.requests.UpdateOrganizationStatusRequest;
import com.dps.teknokent.dto.responses.OrganizationResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.util.InviteCodeGenerator;

@ExtendWith(MockitoExtension.class)
class OrganizationServiceTest {

	private static final UUID ORGANIZATION_ID = UUID.fromString("10000000-0000-0000-0000-000000000011");
	private static final UUID FOUNDER_ID = UUID.fromString("00000000-0000-0000-0000-000000000811");
	private static final UUID ADMIN_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
	private static final UUID OTHER_ID = UUID.fromString("00000000-0000-0000-0000-000000000201");

	@Mock
	private OrganizationRepository organizationRepository;

	@Mock
	private DomainLookupService domainLookupService;

	@Mock
	private InviteCodeGenerator inviteCodeGenerator;

	@Mock
	private StartupAccessService startupAccessService;

	@InjectMocks
	private OrganizationService organizationService;

	@Test
	void findAll_leavesOutStudentsPersonalTeams() {
		Organization startup = new Organization();
		startup.setName("Flexvision");
		Organization personal = new Organization();
		personal.setName("Ayşe Yılmaz");
		personal.setPersonal(true);
		when(organizationRepository.findAll(any(org.springframework.data.domain.Sort.class)))
				.thenReturn(List.of(personal, startup));

		when(domainLookupService.requireUser(OTHER_ID))
				.thenReturn(user(OTHER_ID, UserRole.MENTOR, UserAccountStatus.APPROVED));

		assertThat(organizationService.findAll(OTHER_ID)).extracting(OrganizationResponse::name)
				.containsExactly("Flexvision");
	}

	@Test
	void findById_answersNotFoundForAPersonalTeam() {
		Organization personal = new Organization();
		personal.setId(ORGANIZATION_ID);
		personal.setName("Ayşe Yılmaz");
		personal.setPersonal(true);
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(personal);

		assertThatThrownBy(() -> organizationService.findById(OTHER_ID, ORGANIZATION_ID))
				.isInstanceOf(ResourceNotFoundException.class);
	}

	@Test
	void findAll_isForMentorsAndStaffOnly() {
		when(domainLookupService.requireUser(OTHER_ID))
				.thenReturn(user(OTHER_ID, UserRole.MENTEE, UserAccountStatus.APPROVED));

		assertThatThrownBy(() -> organizationService.findAll(OTHER_ID))
				.isInstanceOf(ResponseStatusException.class)
				.satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
						.isEqualTo(HttpStatus.FORBIDDEN));
		verify(organizationRepository, never()).findAll(any(org.springframework.data.domain.Sort.class));
	}

	@Test
	void findAll_letsAnApprovedMentorBrowseStartups() {
		when(domainLookupService.requireUser(OTHER_ID))
				.thenReturn(user(OTHER_ID, UserRole.MENTOR, UserAccountStatus.APPROVED));
		when(organizationRepository.findAll(any(org.springframework.data.domain.Sort.class))).thenReturn(List.of());

		assertThat(organizationService.findAll(OTHER_ID)).isEmpty();
	}

	@Test
	void findById_refusesSomeoneTheStartupAccessRulesKeepOut() {
		Organization startup = organizationWithFounder("OLDCODE12");
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(startup);
		when(startupAccessService.requireTeamStaffOrMentor(OTHER_ID, ORGANIZATION_ID))
				.thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));

		assertThatThrownBy(() -> organizationService.findById(OTHER_ID, ORGANIZATION_ID))
				.isInstanceOf(ResponseStatusException.class);
	}

	@Test
	void findById_answersTheTeam() {
		Organization startup = organizationWithFounder("OLDCODE12");
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(startup);

		assertThat(organizationService.findById(FOUNDER_ID, ORGANIZATION_ID).name()).isEqualTo("GreenLoop");
		verify(startupAccessService).requireTeamStaffOrMentor(FOUNDER_ID, ORGANIZATION_ID);
	}

	@Test
	void create_isForAdminsOnly() {
		when(domainLookupService.requireUser(FOUNDER_ID))
				.thenReturn(user(FOUNDER_ID, UserRole.MENTEE, UserAccountStatus.APPROVED));

		assertThatThrownBy(() -> organizationService.create(FOUNDER_ID,
				new CreateOrganizationRequest("Kopya", null)))
				.isInstanceOf(ResponseStatusException.class);
		verify(organizationRepository, never()).saveAndFlush(any());
	}

	@Test
	void getInviteCode_allowsFounderAndAdmin() {
		Organization organization = organizationWithFounder("OLDCODE12");
		AppUser founder = organization.getFounder();
		AppUser admin = user(ADMIN_ID, UserRole.ADMIN, UserAccountStatus.APPROVED);

		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);
		when(domainLookupService.requireUser(FOUNDER_ID)).thenReturn(founder);

		var founderView = organizationService.getInviteCode(ORGANIZATION_ID, FOUNDER_ID);
		assertThat(founderView.inviteCode()).isEqualTo("OLDCODE12");

		when(domainLookupService.requireUser(ADMIN_ID)).thenReturn(admin);
		var adminView = organizationService.getInviteCode(ORGANIZATION_ID, ADMIN_ID);
		assertThat(adminView.organizationId()).isEqualTo(ORGANIZATION_ID);
		assertThat(adminView.inviteCode()).isEqualTo("OLDCODE12");
	}

	@Test
	void getInviteCode_rejectsOutsider() {
		Organization organization = organizationWithFounder("OLDCODE12");
		AppUser outsider = user(OTHER_ID, UserRole.MENTOR, UserAccountStatus.APPROVED);

		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);
		when(domainLookupService.requireUser(OTHER_ID)).thenReturn(outsider);

		assertThatThrownBy(() -> organizationService.getInviteCode(ORGANIZATION_ID, OTHER_ID))
				.isInstanceOf(ResponseStatusException.class)
				.hasMessageContaining("admin or the organization founder")
				.satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
						.isEqualTo(HttpStatus.FORBIDDEN));
	}

	@Test
	void regenerateInviteCode_replacesCodeForApprovedFounder() {
		Organization organization = organizationWithFounder("OLDCODE12");
		AppUser founder = organization.getFounder();

		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);
		when(domainLookupService.requireUser(FOUNDER_ID)).thenReturn(founder);
		when(inviteCodeGenerator.nextUnique(any())).thenReturn("NEWCODE8");
		when(organizationRepository.save(organization)).thenReturn(organization);

		var result = organizationService.regenerateInviteCode(ORGANIZATION_ID, FOUNDER_ID);

		assertThat(result.inviteCode()).isEqualTo("NEWCODE8");
		assertThat(organization.getInviteCode()).isEqualTo("NEWCODE8");
	}

	@Test
	void regenerateInviteCode_rejectsPendingFounder() {
		Organization organization = organizationWithFounder("OLDCODE12");
		organization.getFounder().setStatus(UserAccountStatus.PENDING);

		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);
		when(domainLookupService.requireUser(FOUNDER_ID)).thenReturn(organization.getFounder());

		assertThatThrownBy(() -> organizationService.regenerateInviteCode(ORGANIZATION_ID, FOUNDER_ID))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("approved founder");
	}

	@Test
	void regenerateInviteCode_rejectsAdmin() {
		Organization organization = organizationWithFounder("OLDCODE12");
		AppUser admin = user(ADMIN_ID, UserRole.ADMIN, UserAccountStatus.APPROVED);

		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);
		when(domainLookupService.requireUser(ADMIN_ID)).thenReturn(admin);

		assertThatThrownBy(() -> organizationService.regenerateInviteCode(ORGANIZATION_ID, ADMIN_ID))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("approved founder");
	}

	@Test
	void update_storesTheStartupProfileForTheFounder() {
		Organization organization = organizationWithFounder("CODE1234");
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);
		when(domainLookupService.requireUser(FOUNDER_ID)).thenReturn(organization.getFounder());
		when(organizationRepository.save(any(Organization.class))).thenAnswer(call -> call.getArgument(0));

		var response = organizationService.update(ORGANIZATION_ID, new UpdateOrganizationRequest(
				FOUNDER_ID, "Döngü", "Gönüllülük platformu", "dongu.co", "Gönüllüler bulunamıyor",
				"Beceri bazlı eşleştirme", "Elle tutulan listeler", "STK'lar", "SaaS", "Prototip",
				"MVP", List.of("Finans", "Pazarlama"), "Pre-seed", 2026, null));

		assertThat(response.website()).isEqualTo("dongu.co");
		assertThat(response.fundingStage()).isEqualTo("Pre-seed");
		assertThat(response.foundedYear()).isEqualTo(2026);
		assertThat(organization.getFundingStage()).isEqualTo(StartupFundingStage.PRE_SEED);
		assertThat(response.sector()).isEqualTo("SaaS");
		assertThat(response.supportAreas()).containsExactly("Finans", "Pazarlama");
		assertThat(organization.getProblem()).isEqualTo("Gönüllüler bulunamıyor");
		assertThat(organization.getTargetUser()).isEqualTo("STK'lar");
		assertThat(organization.getProgramLevel()).isEqualTo(StartupProgramLevel.MVP);
	}

	@Test
	void update_rejectsAnUnknownMaturity() {
		Organization organization = organizationWithFounder("CODE1234");
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);
		when(domainLookupService.requireUser(FOUNDER_ID)).thenReturn(organization.getFounder());

		assertThatThrownBy(() -> organizationService.update(ORGANIZATION_ID, new UpdateOrganizationRequest(
				FOUNDER_ID, "Döngü", null, null, null, null, null, null, null, "Roket aşaması", null, List.of(),
				null, null, null)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("Roket aşaması");

		verify(organizationRepository, never()).save(any(Organization.class));
	}

	@Test
	void update_rejectsAnUnknownFundingStage() {
		Organization organization = organizationWithFounder("CODE1234");
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);
		when(domainLookupService.requireUser(FOUNDER_ID)).thenReturn(organization.getFounder());

		assertThatThrownBy(() -> organizationService.update(ORGANIZATION_ID, new UpdateOrganizationRequest(
				FOUNDER_ID, "Döngü", null, null, null, null, null, null, null, null, null, List.of(),
				"Melek turu", null, null)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("Melek turu");

		verify(organizationRepository, never()).save(any(Organization.class));
	}

	@Test
	void update_clearsFundingStageAndFoundedYearWhenLeftBlank() {
		Organization organization = organizationWithFounder("CODE1234");
		organization.setFundingStage(StartupFundingStage.SEED);
		organization.setFoundedYear(2024);
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);
		when(domainLookupService.requireUser(FOUNDER_ID)).thenReturn(organization.getFounder());
		when(organizationRepository.save(any(Organization.class))).thenAnswer(call -> call.getArgument(0));

		var response = organizationService.update(ORGANIZATION_ID, new UpdateOrganizationRequest(
				FOUNDER_ID, "Döngü", null, null, null, null, null, null, null, null, null, List.of(), "  ", null,
				null));

		assertThat(response.fundingStage()).isNull();
		assertThat(response.foundedYear()).isNull();
	}

	@Test
	void update_rejectsAnyoneButTheFounder() {
		Organization organization = organizationWithFounder("CODE1234");
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);
		when(domainLookupService.requireUser(OTHER_ID))
				.thenReturn(user(OTHER_ID, UserRole.MENTEE, UserAccountStatus.APPROVED));

		assertThatThrownBy(() -> organizationService.update(ORGANIZATION_ID, new UpdateOrganizationRequest(
				OTHER_ID, "Döngü", null, null, null, null, null, null, null, null, null, List.of(), null, null, null)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("founder");

		verify(organizationRepository, never()).save(any(Organization.class));
	}

	@Test
	void update_dropsBlankAndDuplicateSupportAreas() {
		Organization organization = organizationWithFounder("CODE1234");
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);
		when(domainLookupService.requireUser(FOUNDER_ID)).thenReturn(organization.getFounder());
		when(organizationRepository.save(any(Organization.class))).thenAnswer(call -> call.getArgument(0));

		var response = organizationService.update(ORGANIZATION_ID, new UpdateOrganizationRequest(
				FOUNDER_ID, "Döngü", null, null, null, null, null, null, null, null, null,
				java.util.Arrays.asList("Finans", "   ", "Finans", null, "Pazarlama"), null, null, null));

		assertThat(response.supportAreas()).containsExactly("Finans", "Pazarlama");
	}

	@Test
	void updateStatus_storesTheStatusForTheFounder() {
		Organization organization = organizationWithFounder("CODE1234");
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);
		when(domainLookupService.requireUser(FOUNDER_ID)).thenReturn(organization.getFounder());
		when(organizationRepository.save(any(Organization.class))).thenAnswer(call -> call.getArgument(0));

		var response = organizationService.updateStatus(ORGANIZATION_ID, new UpdateOrganizationStatusRequest(
				FOUNDER_ID, "v0.9.2", "Öğretmen modülü geliştirme aşamasında.", 72));

		assertThat(response.statusVersion()).isEqualTo("v0.9.2");
		assertThat(response.completionPercent()).isEqualTo(72);
		assertThat(organization.getStatusSummary()).isEqualTo("Öğretmen modülü geliştirme aşamasında.");
	}

	@Test
	void updateStatus_rejectsAnyoneButTheFounder() {
		Organization organization = organizationWithFounder("CODE1234");
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);
		when(domainLookupService.requireUser(OTHER_ID))
				.thenReturn(user(OTHER_ID, UserRole.MENTEE, UserAccountStatus.APPROVED));

		assertThatThrownBy(() -> organizationService.updateStatus(ORGANIZATION_ID,
				new UpdateOrganizationStatusRequest(OTHER_ID, "v1.0.0", null, 90)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("founder");

		verify(organizationRepository, never()).save(any(Organization.class));
	}

	@Test
	void resubmit_sendsARejectedStartupBackForApproval() {
		Organization organization = organizationWithFounder("ABC123");
		organization.setApprovalStatus(UserAccountStatus.REJECTED);
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);
		when(organizationRepository.save(organization)).thenReturn(organization);

		organizationService.resubmit(ORGANIZATION_ID, FOUNDER_ID);

		assertThat(organization.getApprovalStatus()).isEqualTo(UserAccountStatus.PENDING);
	}

	@Test
	void resubmit_isTheFoundersAlone() {
		Organization organization = organizationWithFounder("ABC123");
		organization.setApprovalStatus(UserAccountStatus.REJECTED);
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);

		assertThatThrownBy(() -> organizationService.resubmit(ORGANIZATION_ID, OTHER_ID))
				.isInstanceOf(InvalidRequestException.class);

		assertThat(organization.getApprovalStatus()).isEqualTo(UserAccountStatus.REJECTED);
		verify(organizationRepository, never()).save(any(Organization.class));
	}

	@Test
	void resubmit_onlyTakesBackARejectedStartup() {
		Organization organization = organizationWithFounder("ABC123");
		organization.setApprovalStatus(UserAccountStatus.APPROVED);
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);

		assertThatThrownBy(() -> organizationService.resubmit(ORGANIZATION_ID, FOUNDER_ID))
				.isInstanceOf(InvalidRequestException.class);

		assertThat(organization.getApprovalStatus()).isEqualTo(UserAccountStatus.APPROVED);
	}

	@Test
	void resubmit_aStartupWithoutAFounderCannotBeSentBack() {
		Organization organization = organizationWithFounder("ABC123");
		organization.setFounder(null);
		organization.setApprovalStatus(UserAccountStatus.REJECTED);
		when(domainLookupService.requireOrganization(ORGANIZATION_ID)).thenReturn(organization);

		assertThatThrownBy(() -> organizationService.resubmit(ORGANIZATION_ID, FOUNDER_ID))
				.isInstanceOf(InvalidRequestException.class);
	}

	private static Organization organizationWithFounder(String inviteCode) {
		AppUser founder = user(FOUNDER_ID, UserRole.MENTEE, UserAccountStatus.APPROVED);
		Organization organization = new Organization();
		organization.setId(ORGANIZATION_ID);
		organization.setName("GreenLoop");
		organization.setFounder(founder);
		organization.setInviteCode(inviteCode);
		return organization;
	}

	private static AppUser user(UUID id, UserRole role, UserAccountStatus status) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setEmail(id + "@demo.com");
		user.setFullName("Demo");
		user.setRole(role);
		user.setStatus(status);
		return user;
	}
}
