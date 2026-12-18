package com.dps.teknokent.service;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.IskurAnnouncementState;
import com.dps.teknokent.domain.IskurTeamRole;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.dto.requests.IskurAnnounceRequest;
import com.dps.teknokent.dto.responses.IskurWorkspaceResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurTeam;
import com.dps.teknokent.entity.IskurTeamAnnouncement;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurTeamAnnouncementRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * "Ekipleri duyur": tells the placed interns which team they are in, by bell message and e-mail, when the coordinator
 * says so. Placing and moving tell nobody, since the coordinator moves people around until the teams are settled. Each
 * intern hears about a team once; whoever was told about another team before hears that theirs changed.
 */
@Service
@RequiredArgsConstructor
public class IskurTeamAnnouncementService {

	private static final String TEAM_PAGE = "/student";

	private final IskurWorkspaceService workspaces;
	private final IskurInternService interns;
	private final IskurPlacementRepository placements;
	private final IskurTeamRepository teams;
	private final IskurTeamAnnouncementRepository announcements;
	private final AppUserRepository users;
	private final NotificationService notifications;
	private final MailService mailService;
	private final OfficeHoursMailOutboxService outbox;

	/**
	 * The program row stays locked until everyone told is written down, so two presses at once never tell the same
	 * person twice. The e-mails are queued in the same transaction and go out after it commits, each on its own.
	 */
	@Transactional
	public IskurWorkspaceResponse announce(UUID actorId, UUID programId, IskurAnnounceRequest request) {
		Program program = workspaces.requireEditable(actorId, programId);
		List<IskurPlacement> inScope = workspaces.placementsIn(program, request.teamId(), request.unitId());
		Map<UUID, IskurTeamAnnouncement> told = byUser(announcements.findByProgramId(program.getId()));
		Set<UUID> internIds = interns.internIds(program.getId());
		Map<UUID, AppUser> accounts = new HashMap<>();
		users.findAllById(internIds).forEach(user -> accounts.put(user.getId(), user));
		Map<UUID, IskurPlacement> everyPlacement = placements.findByProgramId(program.getId()).stream()
				.collect(Collectors.toMap(IskurPlacement::getUserId, Function.identity()));
		Map<UUID, String> teamNames = teams.findByProgramIdOrderBySortOrderAscCreatedAtAsc(program.getId()).stream()
				.collect(Collectors.toMap(IskurTeam::getId, IskurTeam::getName));
		Instant now = Instant.now();
		for (IskurPlacement placement : inScope) {
			UUID userId = placement.getUserId();
			IskurAnnouncementState state = stateOf(placement, told.get(userId), internIds);
			AppUser intern = accounts.get(userId);
			String teamName = teamNames.get(placement.getTeamId());
			if (!state.isDue() || intern == null || teamName == null) {
				continue;
			}
			IskurTeamAnnouncement announcement = told.getOrDefault(userId,
					new IskurTeamAnnouncement(program.getId(), userId));
			String key = state == IskurAnnouncementState.TEAM_CHANGED ? "iskurTeamReannounced" : "iskurTeamAnnounced";
			UUID mailId = tell(intern, key, teamName, leaderName(placement, everyPlacement, accounts));
			cancelWaitingMail(announcement);
			announcement.tell(placement.getTeamId(), actorId, mailId, now);
			announcements.save(announcement);
		}
		return workspaces.build(program);
	}

	/** An approved team change has its own bell message; that one counts, so announcing later says nothing again. */
	void toldByTeamChange(UUID programId, UUID userId, UUID teamId, Instant now) {
		IskurTeamAnnouncement announcement = announcements.findByProgramIdAndUserId(programId, userId)
				.orElseGet(() -> new IskurTeamAnnouncement(programId, userId));
		cancelWaitingMail(announcement);
		announcement.tell(teamId, null, null, now);
		announcements.save(announcement);
	}

	/** Moved or taken out while the e-mail about the old team still waits: that e-mail must not go any more. */
	@EventListener
	public void onPlacementChanged(IskurPlacementChangedEvent event) {
		announcements.findByProgramIdAndUserId(event.programId(), event.userId())
				.filter(announcement -> !Objects.equals(announcement.getTeamId(), event.teamId()))
				.filter(this::cancelWaitingMail)
				.ifPresent(announcement -> {
					announcement.mailFailed(Instant.now());
					announcements.save(announcement);
				});
	}

	@EventListener
	public void onMailDropped(MailDroppedEvent event) {
		announcements.markMailFailed(event.mailId(), Instant.now());
	}

	static IskurAnnouncementState stateOf(IskurPlacement placement, @Nullable IskurTeamAnnouncement announcement,
			Set<UUID> internIds) {
		if (!internIds.contains(placement.getUserId())) {
			return IskurAnnouncementState.NOT_AN_INTERN;
		}
		if (announcement == null) {
			return IskurAnnouncementState.NOT_TOLD;
		}
		return placement.getTeamId().equals(announcement.getTeamId()) ? IskurAnnouncementState.TOLD
				: IskurAnnouncementState.TEAM_CHANGED;
	}

	static Map<UUID, IskurTeamAnnouncement> byUser(List<IskurTeamAnnouncement> rows) {
		return rows.stream().collect(Collectors.toMap(IskurTeamAnnouncement::getUserId, Function.identity()));
	}

	/** The bell message and the queued e-mail; answers the e-mail's id, or null when none goes. */
	private @Nullable UUID tell(AppUser intern, String key, String teamName, @Nullable String leaderName) {
		String text = leaderName == null ? Texts.get(intern, "notification." + key + ".body", teamName)
				: Texts.get(intern, "notification." + key + ".bodyWithLeader", teamName, leaderName);
		notifications.create(intern, NotificationCategory.GENERAL,
				Texts.get(intern, "notification." + key + ".title"), text, TEAM_PAGE);
		return outbox.enqueueOptional(intern, NotificationCategory.GENERAL,
				Texts.get(intern, "mail." + key + ".subject", teamName),
				Texts.get(intern, "mail.iskurTeam.body", intern.getFullName(), text, mailService.link(TEAM_PAGE)));
	}

	private boolean cancelWaitingMail(IskurTeamAnnouncement announcement) {
		return announcement.getMailId() != null && outbox.cancel(announcement.getMailId());
	}

	/** The member's leader, while they still lead that team and their account is open; null otherwise. */
	private static @Nullable String leaderName(IskurPlacement placement, Map<UUID, IskurPlacement> everyPlacement,
			Map<UUID, AppUser> accounts) {
		IskurPlacement leader = placement.getLeaderId() == null ? null : everyPlacement.get(placement.getLeaderId());
		if (placement.getTeamRole() != IskurTeamRole.MEMBER || leader == null
				|| leader.getTeamRole() != IskurTeamRole.LEADER
				|| !leader.getTeamId().equals(placement.getTeamId())) {
			return null;
		}
		AppUser account = accounts.get(leader.getUserId());
		return account == null ? null : account.getFullName();
	}
}
