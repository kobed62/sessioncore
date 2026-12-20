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
		Map<UUID, Duo> duos,
		Map<UUID, java.util.List<Notice>> noticesByPlayer
) {
	public GameState(long revision, SessionPhase phase, int sessionNumber, SessionSettings settings,
			Map<UUID, Duo> duos) {
		this(revision, phase, sessionNumber, settings, duos, Map.of());
	}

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
		Objects.requireNonNull(noticesByPlayer, "noticesByPlayer");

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
		Map<UUID, java.util.List<Notice>> copiedNotices = new HashMap<>();
		Set<UUID> noticeIds = new HashSet<>();
		for (Map.Entry<UUID, java.util.List<Notice>> entry : noticesByPlayer.entrySet()) {
			UUID recipient = Objects.requireNonNull(entry.getKey(), "notice recipient");
			java.util.List<Notice> backlog = java.util.List.copyOf(Objects.requireNonNull(entry.getValue(), "notice backlog"));
			if (backlog.isEmpty()) throw new IllegalArgumentException("Empty notice backlogs must be omitted");
			if (backlog.size() > Notice.MAX_BACKLOG_PER_PLAYER) throw new IllegalArgumentException("Notice backlog exceeds its configured bound");
			for (Notice notice : backlog) {
				if (!notice.recipientId().equals(recipient)) throw new IllegalArgumentException("Notice recipient does not match backlog key");
				if (!noticeIds.add(notice.id())) throw new IllegalArgumentException("Notice IDs must be unique");
			}
			copiedNotices.put(recipient, backlog);
		}
		noticesByPlayer = Map.copyOf(copiedNotices);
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

	public static GameState create(long revision, SessionPhase phase, int sessionNumber, SessionSettings settings,
			Collection<Duo> duos, Map<UUID, java.util.List<Notice>> noticesByPlayer) {
		Objects.requireNonNull(duos, "duos");
		Map<UUID, Duo> duosById = new HashMap<>();
		for (Duo duo : duos) {
			Objects.requireNonNull(duo, "duo");
			if (duosById.putIfAbsent(duo.id(), duo) != null) throw new IllegalArgumentException("Duo IDs must be unique");
		}
		return new GameState(revision, phase, sessionNumber, settings, duosById, noticesByPlayer);
	}
}
