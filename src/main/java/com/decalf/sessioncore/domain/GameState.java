package com.decalf.sessioncore.domain;

import com.decalf.sessioncore.domain.task.TaskAssignment;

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
		Map<UUID, TaskAssignment> taskAssignmentsByDuo,
		Map<UUID, java.util.List<Notice>> noticesByPlayer,
		Map<UUID, PendingPartnerDeath> pendingPartnerDeaths,
		RoleAssignment roleAssignment,
		Map<UUID, UUID> playerToDuo
) {
	public GameState(long revision, SessionPhase phase, int sessionNumber, SessionSettings settings,
			Map<UUID, Duo> duos) {
		this(revision, phase, sessionNumber, settings, duos, Map.of(), Map.of(), Map.of(), null);
	}

	public GameState(long revision, SessionPhase phase, int sessionNumber, SessionSettings settings,
			Map<UUID, Duo> duos, Map<UUID, java.util.List<Notice>> noticesByPlayer) {
		this(revision, phase, sessionNumber, settings, duos, Map.of(), noticesByPlayer, Map.of(), null);
	}

	public GameState(long revision, SessionPhase phase, int sessionNumber, SessionSettings settings,
			Map<UUID, Duo> duos, Map<UUID, java.util.List<Notice>> noticesByPlayer,
			Map<UUID, PendingPartnerDeath> pendingPartnerDeaths) {
		this(revision, phase, sessionNumber, settings, duos, Map.of(), noticesByPlayer, pendingPartnerDeaths, null);
	}

	public GameState(long revision, SessionPhase phase, int sessionNumber, SessionSettings settings,
			Map<UUID, Duo> duos, Map<UUID, TaskAssignment> taskAssignmentsByDuo,
			Map<UUID, java.util.List<Notice>> noticesByPlayer, Map<UUID, PendingPartnerDeath> pendingPartnerDeaths) {
		this(revision, phase, sessionNumber, settings, duos, taskAssignmentsByDuo, noticesByPlayer, pendingPartnerDeaths, null, Map.of());
	}

	public GameState(long revision, SessionPhase phase, int sessionNumber, SessionSettings settings,
			Map<UUID, Duo> duos, Map<UUID, TaskAssignment> taskAssignmentsByDuo,
			Map<UUID, java.util.List<Notice>> noticesByPlayer, Map<UUID, PendingPartnerDeath> pendingPartnerDeaths,
			RoleAssignment roleAssignment) {
		this(revision, phase, sessionNumber, settings, duos, taskAssignmentsByDuo, noticesByPlayer,
				pendingPartnerDeaths, roleAssignment, Map.of());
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
		Objects.requireNonNull(taskAssignmentsByDuo, "taskAssignmentsByDuo");
		Objects.requireNonNull(noticesByPlayer, "noticesByPlayer");
		Objects.requireNonNull(pendingPartnerDeaths, "pendingPartnerDeaths");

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
		Map<UUID, UUID> reverseIndex = new HashMap<>(copiedDuos.size() * 2);
		for (Duo duo : copiedDuos.values()) {
			reverseIndex.put(duo.playerA(), duo.id());
			reverseIndex.put(duo.playerB(), duo.id());
		}
		playerToDuo = Map.copyOf(reverseIndex);
		Map<UUID, TaskAssignment> copiedAssignments = new HashMap<>();
		Set<UUID> assignmentIds = new HashSet<>();
		for (Map.Entry<UUID, TaskAssignment> entry : taskAssignmentsByDuo.entrySet()) {
			UUID duoId = Objects.requireNonNull(entry.getKey(), "task assignment duo key");
			TaskAssignment assignment = Objects.requireNonNull(entry.getValue(), "task assignment");
			if (!duoId.equals(assignment.duoId())) throw new IllegalArgumentException("Task assignment key must match its duo ID");
			if (assignment.sessionNumber() > sessionNumber) throw new IllegalArgumentException("Task assignment belongs to a future session");
			if (!assignmentIds.add(assignment.id())) throw new IllegalArgumentException("Task assignment IDs must be unique");
			copiedAssignments.put(duoId, assignment);
		}
		taskAssignmentsByDuo = Map.copyOf(copiedAssignments);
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
		Map<UUID, PendingPartnerDeath> copiedPendingDeaths = new HashMap<>();
		for (Map.Entry<UUID, PendingPartnerDeath> entry : pendingPartnerDeaths.entrySet()) {
			UUID target = Objects.requireNonNull(entry.getKey(), "pending death target");
			PendingPartnerDeath pending = Objects.requireNonNull(entry.getValue(), "pending partner death");
			if (!target.equals(pending.targetId())) throw new IllegalArgumentException("Pending death key must match target UUID");
			if (copiedPendingDeaths.putIfAbsent(target, pending) != null) throw new IllegalArgumentException("Duplicate pending death target");
		}
		pendingPartnerDeaths = Map.copyOf(copiedPendingDeaths);
		if (roleAssignment != null) {
			if (phase != SessionPhase.ACTIVE && phase != SessionPhase.PAUSED) throw new IllegalArgumentException("Role assignment requires an active or paused session");
			if (roleAssignment.sessionNumber() != sessionNumber) throw new IllegalArgumentException("Role assignment must belong to the current session");
			for (UUID member : roleAssignment.memberIds()) {
				Duo memberDuo = copiedDuos.get(reverseIndex.get(member));
				if (memberDuo == null || memberDuo.remainingTicks() == 0)
					throw new IllegalArgumentException("Role members must belong to an eligible duo");
			}
			if (!roleAssignment.societyMemberIds().isEmpty()) {
				long distinctSocietyDuos = roleAssignment.societyMemberIds().stream()
					.map(reverseIndex::get).distinct().count();
				if (distinctSocietyDuos != 2) throw new IllegalArgumentException("Secret Society members must come from different duos");
			}
		}
	}

	public static GameState empty(SessionSettings settings) {
		return new GameState(0, SessionPhase.IDLE, 0, settings, Map.of());
	}

	/** Finds a player's duo through the immutable index derived from {@link #duos()}. */
	public java.util.Optional<Duo> findDuoByPlayer(UUID playerId) {
		Objects.requireNonNull(playerId, "playerId");
		UUID duoId = playerToDuo.get(playerId);
		return duoId == null ? java.util.Optional.empty() : java.util.Optional.of(duos.get(duoId));
	}

	/** Returns the other member's UUID when the player is paired. */
	public java.util.Optional<UUID> findPartnerId(UUID playerId) {
		return findDuoByPlayer(playerId).map(duo -> duo.playerA().equals(playerId) ? duo.playerB() : duo.playerA());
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
		return create(revision, phase, sessionNumber, settings, duos, noticesByPlayer, Map.of());
	}

	public static GameState create(long revision, SessionPhase phase, int sessionNumber, SessionSettings settings,
			Collection<Duo> duos, Map<UUID, java.util.List<Notice>> noticesByPlayer,
			Map<UUID, PendingPartnerDeath> pendingPartnerDeaths) {
		return create(revision, phase, sessionNumber, settings, duos, Map.of(), noticesByPlayer, pendingPartnerDeaths);
	}

	public static GameState create(long revision, SessionPhase phase, int sessionNumber, SessionSettings settings,
			Collection<Duo> duos, Map<UUID, TaskAssignment> taskAssignmentsByDuo,
			Map<UUID, java.util.List<Notice>> noticesByPlayer,
			Map<UUID, PendingPartnerDeath> pendingPartnerDeaths) {
		return create(revision, phase, sessionNumber, settings, duos, taskAssignmentsByDuo, noticesByPlayer,
				pendingPartnerDeaths, null);
	}

	public static GameState create(long revision, SessionPhase phase, int sessionNumber, SessionSettings settings,
			Collection<Duo> duos, Map<UUID, TaskAssignment> taskAssignmentsByDuo,
			Map<UUID, java.util.List<Notice>> noticesByPlayer,
			Map<UUID, PendingPartnerDeath> pendingPartnerDeaths, RoleAssignment roleAssignment) {
		Objects.requireNonNull(duos, "duos");
		Map<UUID, Duo> duosById = new HashMap<>();
		for (Duo duo : duos) {
			Objects.requireNonNull(duo, "duo");
			if (duosById.putIfAbsent(duo.id(), duo) != null) throw new IllegalArgumentException("Duo IDs must be unique");
		}
		return new GameState(revision, phase, sessionNumber, settings, duosById, taskAssignmentsByDuo,
				noticesByPlayer, pendingPartnerDeaths, roleAssignment);
	}
}
