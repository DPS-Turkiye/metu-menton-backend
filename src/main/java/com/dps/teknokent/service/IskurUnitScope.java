package com.dps.teknokent.service;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.IskurPlacement;
import com.dps.teknokent.entity.IskurTeam;
import com.dps.teknokent.entity.IskurUnit;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurPlacementRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
import com.dps.teknokent.repository.IskurUnitRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.ProgramCoordination;

import lombok.RequiredArgsConstructor;

/**
 * Which of a program's İŞKUR teams a coordinator oversees (18 Dec): the teams in the units they coordinate, and in the
 * units that have no coordinator, which includes a unit whose coordinator no longer runs the program. An admin oversees
 * every team. The weekly-log table, the coordinators' queue and
 * their week pages all keep to it.
 */
@Component
@RequiredArgsConstructor
public class IskurUnitScope {

	private final AppUserRepository users;
	private final IskurUnitRepository units;
	private final IskurTeamRepository teams;
	private final ProgramRepository programs;
	private final ProgramCoordinatorRepository programCoordinators;
	private final IskurPlacementRepository placements;

	/** Answers whether the caller oversees a team of the program, by team id. */
	Predicate<UUID> teamsOf(UUID actorId, UUID programId) {
		if (isAdmin(actorId)) {
			return teamId -> true;
		}
		Set<UUID> ownUnits = unitsOf(actorId, programId).stream()
				.map(IskurUnit::getId)
				.collect(Collectors.toSet());
		Set<UUID> ownTeams = teams.findByProgramIdOrderBySortOrderAscCreatedAtAsc(programId).stream()
				.filter(team -> ownUnits.contains(team.getUnitId()))
				.map(IskurTeam::getId)
				.collect(Collectors.toSet());
		return ownTeams::contains;
	}

	/** Whether the caller oversees all of the program's units, so that a total over them is theirs to read. */
	boolean overseesEveryUnit(UUID actorId, UUID programId) {
		return isAdmin(actorId) || unitsOf(actorId, programId).size() == units
				.findByProgramIdOrderBySortOrderAscCreatedAtAsc(programId).size();
	}

	private boolean isAdmin(UUID actorId) {
		return users.findById(actorId).filter(actor -> actor.has(UserRole.ADMIN)).isPresent();
	}

	/** The units a coordinator oversees; an admin is let through before this. */
	private List<IskurUnit> unitsOf(UUID actorId, UUID programId) {
		List<UUID> coordinatorIds = programs.findById(programId)
				.map(program -> ProgramCoordination.coordinatorIds(program, programCoordinators))
				.orElse(List.of());
		return units.findByProgramIdOrderBySortOrderAscCreatedAtAsc(programId).stream()
				.filter(unit -> unit.getCoordinatorId() == null || unit.getCoordinatorId().equals(actorId)
						|| !coordinatorIds.contains(unit.getCoordinatorId()))
				.toList();
	}

	/**
	 * Answers whether the caller oversees a student of the program, by user id: one placed in a team they oversee, or
	 * not placed yet (Arya, 22 Dec: a student waiting for a team is every coordinator's).
	 */
	Predicate<UUID> studentsOf(UUID actorId, UUID programId) {
		Predicate<UUID> ownTeams = teamsOf(actorId, programId);
		Set<UUID> others = placements.findByProgramId(programId).stream()
				.filter(placement -> !ownTeams.test(placement.getTeamId()))
				.map(IskurPlacement::getUserId)
				.collect(Collectors.toSet());
		return studentId -> !others.contains(studentId);
	}
}
