package com.decalf.sessioncore.domain;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Selects one Boogeyman and a two-player Society from separate duos. */
public final class RoleRules {
	private static final List<String> CODEWORDS = List.of("CINDER", "MOSS", "EMBER", "RIVER", "THISTLE", "COMET", "HOLLOW", "LANTERN");

	public Optional<RoleAssignment> distribute(int sessionNumber, Map<UUID, Duo> duos, UUID assignmentId) {
		List<Duo> eligible = duos.values().stream().filter(duo -> duo.remainingTicks() > 0)
				.sorted(Comparator.comparing(duo -> duo.id().toString())).toList();
		if (eligible.size() < 2) return Optional.empty();
		List<UUID> society = new ArrayList<>();
		Duo firstSocietyDuo = eligible.get(indexFor(sessionNumber + ":society:first:" + assignmentId, eligible.size()));
		int secondIndex = (eligible.indexOf(firstSocietyDuo) + 1) % eligible.size();
		Duo secondSocietyDuo = eligible.get(secondIndex);
		society.add(selectPlayer(firstSocietyDuo, sessionNumber, assignmentId, 0));
		society.add(selectPlayer(secondSocietyDuo, sessionNumber, assignmentId, 1));
		List<UUID> remaining = eligible.stream().flatMap(duo -> java.util.stream.Stream.of(duo.playerA(), duo.playerB()))
				.filter(player -> !society.contains(player)).sorted(Comparator.comparing(UUID::toString)).toList();
		if (remaining.isEmpty()) return Optional.empty();
		UUID boogeyman = remaining.get(indexFor(sessionNumber + ":boogeyman:" + assignmentId, remaining.size()));
		Set<UUID> participants = eligible.stream().flatMap(duo -> java.util.stream.Stream.of(duo.playerA(), duo.playerB()))
				.collect(java.util.stream.Collectors.toUnmodifiableSet());
		String codeword = CODEWORDS.get(indexFor(sessionNumber + ":codeword:" + assignmentId, CODEWORDS.size()));
		return Optional.of(new RoleAssignment(assignmentId, sessionNumber, boogeyman, Set.copyOf(society), participants, codeword));
	}

	public Optional<RoleAssignment> revokeIneligible(RoleAssignment assignment, Map<UUID, Duo> duos) {
		if (assignment == null) return Optional.empty();
		java.util.Map<UUID, UUID> playerToDuo = new java.util.HashMap<>(duos.size() * 2);
		for (Duo duo : duos.values()) {
			playerToDuo.put(duo.playerA(), duo.id());
			playerToDuo.put(duo.playerB(), duo.id());
		}
		for (UUID member : assignment.memberIds()) {
			UUID duoId = playerToDuo.get(member);
			Duo duo = duoId == null ? null : duos.get(duoId);
			if (duo == null || duo.remainingTicks() == 0) return Optional.empty();
		}
		return Optional.of(assignment);
	}

	private UUID selectPlayer(Duo duo, int sessionNumber, UUID assignmentId, int offset) {
		String stableChoice = sessionNumber + ":" + assignmentId + ":" + duo.id() + ":" + offset;
		return (stableChoice.hashCode() & 1) == 0 ? duo.playerA() : duo.playerB();
	}

	private int indexFor(String input, int size) {
		return Math.floorMod(input.hashCode(), size);
	}
}
