package com.dps.teknokent.service;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.dps.teknokent.domain.UserRole;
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
		if (users.findById(actorId).filter(actor -> actor.has(UserRole.ADMIN)).isPresent()) {
			return teamId -> true;
		}
		List<UUID> coordinatorIds = programs.findById(programId)
				.map(program -> ProgramCoordination.coordinatorIds(program, programCoordinators))
				.orElse(List.of());
		Set<UUID> ownUnits = units.findByProgramIdOrderBySortOrderAscCreatedAtAsc(programId).stream()
				.filter(unit -> unit.getCoordinatorId() == null || unit.getCoordinatorId().equals(actorId)
						|| !coordinatorIds.contains(unit.getCoordinatorId()))
				.map(IskurUnit::getId)
				.collect(Collectors.toSet());
		Set<UUID> ownTeams = teams.findByProgramIdOrderBySortOrderAscCreatedAtAsc(programId).stream()
				.filter(team -> ownUnits.contains(team.getUnitId()))
				.map(IskurTeam::getId)
				.collect(Collectors.toSet());
		return ownTeams::contains;
	}

	/**
	 * Answers whether the caller oversees a student of the program: one not placed, or placed in a team they oversee.
	 */
	boolean oversees(UUID actorId, UUID programId, UUID studentId) {
		return placements.findByProgramIdAndUserId(programId, studentId)
				.map(placement -> teamsOf(actorId, programId).test(placement.getTeamId()))
				.orElse(true);
	}
}
