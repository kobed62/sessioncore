package com.decalf.sessioncore.domain;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable authoritative snapshot for session and duo balance state.
 * Settings are future-session defaults in IDLE/ENDED and pinned for the current session in ACTIVE/PAUSED.
 */
public record GameState(
		long revision,
		SessionPhase phase,
		int sessionNumber,
		SessionSettings settings,
		Map<UUID, Duo> duos
) {
	public GameState {
		if (revision < 0) {
			throw new IllegalArgumentException("Revision cannot be negative");
		}
		Objects.requireNonNull(phase, "phase");
		if (sessionNumber < 0) {
			throw new IllegalArgumentException("Session number cannot be negative");
		}
		if (phase == SessionPhase.IDLE && sessionNumber != 0) {
			throw new IllegalArgumentException("IDLE must have session number 0");
		}
		if (phase != SessionPhase.IDLE && sessionNumber == 0) {
			throw new IllegalArgumentException("IDLE must have session number 0; other phases must have a positive session number");
		}
		Objects.requireNonNull(settings, "settings");
		Objects.requireNonNull(duos, "duos");

		Map<UUID, Duo> copiedDuos = new HashMap<>();
		Set<UUID> members = new HashSet<>();
		for (Map.Entry<UUID, Duo> entry : duos.entrySet()) {
			UUID id = Objects.requireNonNull(entry.getKey(), "duo map key");
			Duo duo = Objects.requireNonNull(entry.getValue(), "duo");
			if (!id.equals(duo.id())) {
				throw new IllegalArgumentException("Duo map key must match its duo ID");
			}
			if (duo.remainingTicks() > settings.maximumBalanceTicks()) {
				throw new IllegalArgumentException("Duo balance exceeds the configured maximum");
			}
			if (copiedDuos.putIfAbsent(id, duo) != null) {
				throw new IllegalArgumentException("Duo IDs must be unique");
			}
			if (!members.add(duo.playerA()) || !members.add(duo.playerB())) {
				throw new IllegalArgumentException("A player cannot belong to more than one duo");
			}
		}
		duos = Map.copyOf(copiedDuos);
	}

	public static GameState empty(SessionSettings settings) {
		return new GameState(0, SessionPhase.IDLE, 0, settings, Map.of());
	}

	public static GameState create(
			long revision,
			SessionPhase phase,
			int sessionNumber,
			SessionSettings settings,
			Collection<Duo> duos
	) {
		Objects.requireNonNull(duos, "duos");
		Map<UUID, Duo> duosById = new HashMap<>();
		for (Duo duo : duos) {
			Objects.requireNonNull(duo, "duo");
			if (duosById.putIfAbsent(duo.id(), duo) != null) {
				throw new IllegalArgumentException("Duo IDs must be unique");
			}
		}
		return new GameState(revision, phase, sessionNumber, settings, duosById);
	}
}
