package com.decalf.sessioncore.domain;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class DuoRules {
	public Transition pair(GameState state, GameAction.PairPlayers action, DecisionContext context) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		Objects.requireNonNull(context, "context");
		if (state.phase() == SessionPhase.ACTIVE) {
			return Transition.rejected(state, "Duos cannot be changed during an active session");
		}
		if (action.playerA().equals(action.playerB())) {
			return Transition.rejected(state, "A player cannot be paired with themself");
		}
		if (state.duos().containsKey(action.duoId())) {
			return Transition.rejected(state, "Duo ID is already in use");
		}
		for (Duo existing : state.duos().values()) {
			if (existing.playerA().equals(action.playerA()) || existing.playerB().equals(action.playerA())
					|| existing.playerA().equals(action.playerB()) || existing.playerB().equals(action.playerB())) {
				return Transition.rejected(state, "A player already belongs to a duo");
			}
		}
		SessionSettings pairingSettings = state.phase() == SessionPhase.PAUSED
				? state.settings()
				: context.nextSessionSettings();
		if (state.duos().values().stream().anyMatch(duo -> duo.remainingTicks() > pairingSettings.maximumBalanceTicks())) {
			return Transition.rejected(state, "An existing duo balance exceeds the next session maximum");
		}

		long nextRevision;
		try {
			nextRevision = Math.incrementExact(state.revision());
		} catch (ArithmeticException overflow) {
			return Transition.rejected(state, "Revision cannot be incremented");
		}

		Duo duo = new Duo(
				action.duoId(), action.playerA(), action.playerB(), pairingSettings.initialBalanceTicks()
		);
		Map<UUID, Duo> nextDuos = new HashMap<>(state.duos());
		nextDuos.put(duo.id(), duo);
		GameState paired = new GameState(
				nextRevision, state.phase(), state.sessionNumber(), pairingSettings, nextDuos
		);
		return Transition.accepted(paired, "Duo paired");
	}
}
