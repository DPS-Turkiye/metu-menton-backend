package com.dps.teknokent.service;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.StartupFundingStage;
import com.dps.teknokent.domain.StartupMaturity;
import com.dps.teknokent.domain.StartupProgramLevel;
import com.dps.teknokent.domain.StartupSector;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateOrganizationRequest;
import com.dps.teknokent.dto.requests.UpdateOrganizationRequest;
import com.dps.teknokent.dto.requests.UpdateOrganizationStatusRequest;
import com.dps.teknokent.dto.responses.OrganizationInviteResponse;
import com.dps.teknokent.dto.responses.OrganizationResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.security.AdminAccess;
import com.dps.teknokent.util.InviteCodeGenerator;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class OrganizationService {

	private final OrganizationRepository organizationRepository;
	private final DomainLookupService domainLookupService;
	private final InviteCodeGenerator inviteCodeGenerator;
	private final StartupAccessService startupAccessService;

	/** Every startup's profile, for approved mentors and staff. */
	@Transactional(readOnly = true)
	public List<OrganizationResponse> findAll(UUID actorId) {
		AppUser actor = domainLookupService.requireUser(actorId);
		boolean allowed = actor.has(UserRole.MENTOR) || actor.has(UserRole.COORDINATOR)
				|| actor.has(UserRole.ADMIN);
		if (!allowed || actor.getStatus() != UserAccountStatus.APPROVED) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN,
					Texts.forRequest("error.startupDirectoryForbidden"));
		}
		return organizationRepository.findAll(Sort.by(Sort.Direction.ASC, "name")).stream()
				.filter(organization -> !organization.isPersonal())
				.map(OrganizationResponse::fromEntity)
				.toList();
	}

	/**
	 * A student's personal team is no startup page anyone can open, its owner included. Otherwise the startup's
	 * team, its staff and the mentors working with it.
	 */
	@Transactional(readOnly = true)
	public OrganizationResponse findById(UUID actorId, UUID id) {
		Organization organization = domainLookupService.requireOrganization(id);
		if (organization.isPersonal()) {
			throw new ResourceNotFoundException("Organization not found: " + id);
		}
		startupAccessService.requireTeamStaffOrMentor(actorId, id);
		return OrganizationResponse.fromEntity(organization);
	}

	/** A bare startup with no founder: an admin's tool, since a startup is otherwise made by signing up. */
	@Transactional
	public OrganizationResponse create(UUID actorId, CreateOrganizationRequest request) {
		AdminAccess.requireAdmin(domainLookupService.requireUser(actorId));
		return OrganizationResponse.fromEntity(organizationRepository.saveAndFlush(Organization.fromRequest(request)));
	}

	// Not gated on APPROVED, unlike regenerateInviteCode: a founder waiting on
	// coordinator review still needs to fix a typo or add a missing detail.
	@Transactional
	public OrganizationResponse update(UUID organizationId, UpdateOrganizationRequest request) {
		Organization organization = domainLookupService.requireOrganization(organizationId);
		domainLookupService.requireUser(request.actorId());
		if (!isFounder(organization, request.actorId())) {
			throw new InvalidRequestException("Only the organization founder can edit the startup profile");
		}

		organization.setName(TextUtils.trim(request.name()));
		organization.setDescription(TextUtils.normalizeOptional(request.description()));
		organization.setWebsite(TextUtils.normalizeOptional(request.website()));
		organization.setProblem(TextUtils.normalizeOptional(request.problem()));
		organization.setSolution(TextUtils.normalizeOptional(request.solution()));
		organization.setCurrentSolution(TextUtils.normalizeOptional(request.currentSolution()));
		organization.setTargetUser(TextUtils.normalizeOptional(request.targetUser()));
		organization.setSector(StartupSector.requireValidOrNull(request.sector()));
		organization.setMaturity(StartupMaturity.requireValidOrNull(request.maturity()));
		organization.setProgramLevel(StartupProgramLevel.requireValidOrNull(request.programLevel()));
		organization.setFundingStage(StartupFundingStage.requireValidOrNull(request.fundingStage()));
		organization.setFoundedYear(request.foundedYear());
		if (request.mvpUrl() != null) {
			organization.setMvpUrl(TextUtils.normalizeOptional(request.mvpUrl()));
		}
		// Mutated in place: replacing the list on a managed entity makes Hibernate
		// clear() the old instance during merge, which threw on an immutable list.
		organization.getSupportAreas().clear();
		organization.getSupportAreas().addAll(TextUtils.normalizedList(request.supportAreas()));

		return OrganizationResponse.fromEntity(organizationRepository.save(organization));
	}

	@Transactional
	public OrganizationResponse updateStatus(UUID organizationId, UpdateOrganizationStatusRequest request) {
		Organization organization = domainLookupService.requireOrganization(organizationId);
		domainLookupService.requireUser(request.actorId());
		if (!isFounder(organization, request.actorId())) {
			throw new InvalidRequestException("Only the organization founder can edit the startup status");
		}

		organization.setStatusVersion(TextUtils.normalizeOptional(request.statusVersion()));
		organization.setStatusSummary(TextUtils.normalizeOptional(request.statusSummary()));
		organization.setCompletionPercent(request.completionPercent());
		return OrganizationResponse.fromEntity(organizationRepository.save(organization));
	}

	@Transactional(readOnly = true)
	public OrganizationInviteResponse getInviteCode(UUID organizationId, UUID actorId) {
		Organization organization = domainLookupService.requireOrganization(organizationId);
		AppUser actor = domainLookupService.requireUser(actorId);
		if (!isAdmin(actor) && !isFounder(organization, actorId)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN,
					"Only an admin or the organization founder can view the invite code");
		}
		if (organization.getInviteCode() == null) {
			throw new InvalidRequestException("Invite code has not been generated yet.");
		}
		return new OrganizationInviteResponse(organization.getId(), organization.getInviteCode());
	}

	@Transactional
	public OrganizationInviteResponse regenerateInviteCode(UUID organizationId, UUID actorId) {
		Organization organization = domainLookupService.requireOrganization(organizationId);
		AppUser actor = domainLookupService.requireUser(actorId);
		if (!isFounder(organization, actorId) || actor.getStatus() != UserAccountStatus.APPROVED) {
			throw new InvalidRequestException("Only the approved founder can regenerate the invite code");
		}

		String current = organization.getInviteCode();
		String inviteCode = inviteCodeGenerator.nextUnique(
				code -> code.equals(current) || organizationRepository.existsByInviteCode(code));
		organization.setInviteCode(inviteCode);
		organizationRepository.save(organization);
		return new OrganizationInviteResponse(organization.getId(), inviteCode);
	}

	/** After a coordinator's rejection, the founder fixes the startup and sends it back for approval. */
	@Transactional
	public OrganizationResponse resubmit(UUID organizationId, UUID actorId) {
		Organization organization = domainLookupService.requireOrganization(organizationId);
		if (!isFounder(organization, actorId) || organization.getApprovalStatus() != UserAccountStatus.REJECTED) {
			throw new InvalidRequestException("Only the founder can send a rejected startup back for approval");
		}
		organization.setApprovalStatus(UserAccountStatus.PENDING);
		return OrganizationResponse.fromEntity(organizationRepository.save(organization));
	}

	private static boolean isAdmin(AppUser actor) {
		return actor.has(UserRole.ADMIN);
	}

	private static boolean isFounder(Organization organization, UUID actorId) {
		return organization.getFounder() != null && actorId.equals(organization.getFounder().getId());
	}
}
