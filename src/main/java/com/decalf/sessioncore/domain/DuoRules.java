package com.decalf.sessioncore.domain;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import com.decalf.sessioncore.domain.task.TaskRules;

public final class DuoRules {
	public Transition pair(GameState state, GameAction.PairPlayers action, DecisionContext context) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		Objects.requireNonNull(context, "context");
		if (state.phase() == SessionPhase.ACTIVE) {
			return Transition.rejected(state, "Duos cannot be changed during an active session");
		}
		if (state.phase() != SessionPhase.IDLE && action.initialBalanceTicks().isEmpty()) {
			return Transition.rejected(state, "Pairing after a session has started requires an explicit balance");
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
		SessionSettings pairingSettings = state.phase() == SessionPhase.IDLE || state.phase() == SessionPhase.ENDED
				? context.nextSessionSettings() : state.settings();
		if (state.duos().values().stream().anyMatch(duo -> duo.remainingTicks() > pairingSettings.maximumBalanceTicks())) {
			return Transition.rejected(state, "An existing duo balance exceeds the next session maximum");
		}

		long nextRevision;
		try {
			nextRevision = Math.incrementExact(state.revision());
		} catch (ArithmeticException overflow) {
			return Transition.rejected(state, "Revision cannot be incremented");
		}

		long initialBalance = action.initialBalanceTicks().orElse(pairingSettings.initialBalanceTicks());
		if (initialBalance < 0 || initialBalance > pairingSettings.maximumBalanceTicks()) {
			return Transition.rejected(state, "Explicit duo balance must be within the configured maximum");
		}
		Duo duo = new Duo(action.duoId(), action.playerA(), action.playerB(), initialBalance);
		Map<UUID, Duo> nextDuos = new HashMap<>(state.duos());
		nextDuos.put(duo.id(), duo);
		GameState paired = new GameState(
				nextRevision, state.phase(), state.sessionNumber(), pairingSettings, nextDuos,
				state.taskAssignmentsByDuo(), state.noticesByPlayer(), state.pendingPartnerDeaths()
		);
		return Transition.accepted(paired, "Duo paired with " + initialBalance + " ticks");
	}

	public Transition unpair(GameState state, GameAction.UnpairPlayer action) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		if (state.phase() == SessionPhase.ACTIVE) {
			return Transition.rejected(state, "Duos cannot be changed during an active session");
		}
		Duo target = state.duos().values().stream()
				.filter(duo -> duo.playerA().equals(action.playerId()) || duo.playerB().equals(action.playerId()))
				.findFirst().orElse(null);
		if (target == null) return Transition.rejected(state, "Player does not belong to a duo");
		long revision;
		try {
			revision = Math.incrementExact(state.revision());
		} catch (ArithmeticException overflow) {
			return Transition.rejected(state, "Revision cannot be incremented");
		}
		Map<UUID, Duo> duos = new HashMap<>(state.duos());
		duos.remove(target.id());
		GameState unpaired = new GameState(revision, state.phase(), state.sessionNumber(), state.settings(), duos,
				TaskRules.voidPendingAssignments(state.taskAssignmentsByDuo(), java.util.Set.of(target.id())),
				state.noticesByPlayer(), state.pendingPartnerDeaths());
		return Transition.accepted(unpaired, "Duo unpaired; removed balance " + target.remainingTicks() + " ticks");
	}
}
