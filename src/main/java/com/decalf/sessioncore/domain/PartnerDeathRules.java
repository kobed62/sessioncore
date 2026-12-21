package com.decalf.sessioncore.domain;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Clears a durable partner-death intent only when its accepted event still matches. */
public final class PartnerDeathRules {
	public Transition reconcile(GameState state, GameAction.ReconcilePartnerDeath action) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		PendingPartnerDeath pending = state.pendingPartnerDeaths().get(action.targetId());
		if (pending == null || !pending.eventId().equals(action.eventId())) {
			return Transition.noChange(state, "Partner-death marker no longer matches");
		}
		try {
			Map<java.util.UUID, PendingPartnerDeath> markers = new HashMap<>(state.pendingPartnerDeaths());
			markers.remove(action.targetId());
			GameState changed = new GameState(Math.incrementExact(state.revision()), state.phase(), state.sessionNumber(),
					state.settings(), state.duos(), state.taskAssignmentsByDuo(), state.noticesByPlayer(), markers, state.roleAssignment());
			return Transition.accepted(changed, "Partner-death marker reconciled");
		} catch (ArithmeticException overflow) {
			return Transition.rejected(state, "Revision cannot be incremented");
		}
	}
}
