package com.decalf.sessioncore.domain;

import com.decalf.sessioncore.domain.task.TaskAssignment;
import com.decalf.sessioncore.domain.task.TaskCatalog;
import com.decalf.sessioncore.domain.task.TaskRules;

import java.util.Objects;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SessionRules {
	private final TaskRules taskRules = new TaskRules();

	public Transition start(GameState state, SessionSettings nextSettings, java.util.Optional<TaskCatalog> catalog) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(nextSettings, "nextSettings");
		Objects.requireNonNull(catalog, "catalog");
		if (state.phase() != SessionPhase.IDLE && state.phase() != SessionPhase.ENDED) {
			return Transition.rejected(state, "A session can start only from IDLE or ENDED");
		}
		if (state.duos().values().stream().noneMatch(duo -> duo.remainingTicks() > 0)) {
			return Transition.rejected(state, "At least one duo with positive time is required to start");
		}
		if (state.duos().values().stream().anyMatch(duo -> duo.remainingTicks() > nextSettings.maximumBalanceTicks())) {
			return Transition.rejected(state, "A duo balance exceeds the next session maximum");
		}
		if (catalog.isEmpty() || catalog.orElseThrow().definitions().isEmpty()) {
			return Transition.rejected(state, "A valid task catalog is required to start a session");
		}

		int nextSessionNumber;
		long nextRevision;
		try {
			nextSessionNumber = Math.incrementExact(state.sessionNumber());
			nextRevision = Math.incrementExact(state.revision());
		} catch (ArithmeticException overflow) {
			return Transition.rejected(state, "Session number or revision cannot be incremented");
		}

		Map<UUID, TaskAssignment> assignments = taskRules.assign(nextSessionNumber, state.duos().values(), catalog.orElseThrow());
		List<PlannedEffect> effects = new ArrayList<>();
		assignments.entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.comparing(UUID::toString)))
				.forEach(entry -> {
					Duo duo = state.duos().get(entry.getKey());
					effects.add(new PlannedEffect.DeliverTaskAssignment(entry.getValue().id(), duo.id(), duo.playerA(), duo.playerB()));
				});
		GameState started = new GameState(
				nextRevision,
				SessionPhase.ACTIVE,
				nextSessionNumber,
				nextSettings,
				state.duos(),
			assignments, state.noticesByPlayer(), state.pendingPartnerDeaths(), null
		);
		return Transition.accepted(started, "Session started with " + assignments.size() + " task assignment(s)", effects);
	}

	public Transition pause(GameState state) {
		return changePhase(state, SessionPhase.ACTIVE, SessionPhase.PAUSED, "Session paused");
	}

	public Transition resume(GameState state) {
		return changePhase(state, SessionPhase.PAUSED, SessionPhase.ACTIVE, "Session resumed");
	}

	public Transition end(GameState state) {
		Objects.requireNonNull(state, "state");
		if (state.phase() != SessionPhase.ACTIVE && state.phase() != SessionPhase.PAUSED) {
			return Transition.rejected(state, "A session can end only from ACTIVE or PAUSED");
		}
		return taskRules.settleAtSessionEnd(state);
	}

	private Transition changePhase(GameState state, SessionPhase expected, SessionPhase next, String message) {
		Objects.requireNonNull(state, "state");
		if (state.phase() != expected) {
			return Transition.rejected(state, "Cannot change session from " + state.phase() + " to " + next);
		}
		return withPhase(state, next, message);
	}

	private Transition withPhase(GameState state, SessionPhase phase, String message) {
		long nextRevision;
		try {
			nextRevision = Math.incrementExact(state.revision());
		} catch (ArithmeticException overflow) {
			return Transition.rejected(state, "Revision cannot be incremented");
		}

		GameState changed = new GameState(
				nextRevision, phase, state.sessionNumber(), state.settings(), state.duos(), state.taskAssignmentsByDuo(),
				state.noticesByPlayer(), state.pendingPartnerDeaths(), phase == SessionPhase.ENDED ? null : state.roleAssignment()
		);
		return Transition.accepted(changed, message);
	}
}
