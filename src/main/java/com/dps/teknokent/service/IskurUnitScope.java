package com.dps.teknokent.service;

import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.IskurTeam;
import com.dps.teknokent.entity.IskurUnit;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.IskurTeamRepository;
import com.dps.teknokent.repository.IskurUnitRepository;

import lombok.RequiredArgsConstructor;

/**
 * Which of a program's İŞKUR teams a coordinator oversees (18 Dec): the teams in the units they coordinate, and in the
 * units that have no coordinator yet. An admin oversees every team. The weekly-log table, the coordinators' queue and
 * their week pages all keep to it.
 */
@Component
@RequiredArgsConstructor
public class IskurUnitScope {

	private final AppUserRepository users;
	private final IskurUnitRepository units;
	private final IskurTeamRepository teams;

	/** Answers whether the caller oversees a team of the program, by team id. */
	Predicate<UUID> teamsOf(UUID actorId, UUID programId) {
		if (users.findById(actorId).filter(actor -> actor.has(UserRole.ADMIN)).isPresent()) {
			return teamId -> true;
		}
		Set<UUID> ownUnits = units.findByProgramIdOrderBySortOrderAscCreatedAtAsc(programId).stream()
				.filter(unit -> unit.getCoordinatorId() == null || unit.getCoordinatorId().equals(actorId))
				.map(IskurUnit::getId)
				.collect(Collectors.toSet());
		Set<UUID> ownTeams = teams.findByProgramIdOrderBySortOrderAscCreatedAtAsc(programId).stream()
				.filter(team -> ownUnits.contains(team.getUnitId()))
				.map(IskurTeam::getId)
				.collect(Collectors.toSet());
		return ownTeams::contains;
	}
}
