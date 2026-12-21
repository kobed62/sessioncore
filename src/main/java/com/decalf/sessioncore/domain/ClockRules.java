package com.decalf.sessioncore.domain;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import com.decalf.sessioncore.domain.task.TaskAssignment;
import com.decalf.sessioncore.domain.task.TaskRules;

public final class ClockRules {
	public Transition advance(GameState state, Set<UUID> onlinePlayers) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(onlinePlayers, "onlinePlayers");
		if (state.phase() != SessionPhase.ACTIVE) return Transition.noChange(state, "Clock does not advance outside ACTIVE");

		long revision;
		try {
			revision = Math.incrementExact(state.revision());
		} catch (ArithmeticException overflow) {
			return Transition.rejected(state, "Revision cannot be incremented");
		}

		Map<UUID, Duo> changedDuos = null;
		Set<UUID> eliminated = new java.util.HashSet<>();
		boolean tierCrossed = false;
		for (Duo duo : state.duos().values()) {
			if (duo.remainingTicks() == 0 || (!state.settings().tickOfflineDuos()
					&& !onlinePlayers.contains(duo.playerA()) && !onlinePlayers.contains(duo.playerB()))) continue;

			long nextTicks = Math.max(0, duo.remainingTicks() - 1);
			if (nextTicks == duo.remainingTicks()) continue;
			if (changedDuos == null) changedDuos = new HashMap<>(state.duos());
			changedDuos.put(duo.id(), new Duo(duo.id(), duo.playerA(), duo.playerB(), nextTicks));
			if (nextTicks == 0) eliminated.add(duo.id());
			tierCrossed |= LifeTierRules.derive(duo.remainingTicks(), state.settings())
					!= LifeTierRules.derive(nextTicks, state.settings());
		}
		if (changedDuos == null) return Transition.noChange(state, "No eligible duo clock changed");

		Map<UUID, TaskAssignment> assignments = TaskRules.voidPendingAssignments(state.taskAssignmentsByDuo(), eliminated);
		GameState next = new GameState(revision, state.phase(), state.sessionNumber(), state.settings(), changedDuos,
				assignments, state.noticesByPlayer(), state.pendingPartnerDeaths());
		return tierCrossed
				? Transition.accepted(next, "Clock advanced across a life tier")
				: Transition.dirty(next, "Clock advanced");
	}
}
