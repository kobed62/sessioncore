package com.decalf.sessioncore.domain;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import com.decalf.sessioncore.domain.task.TaskRules;

public final class DuoRules {
	public Transition pairAvailable(GameState state, GameAction.AutoPairPlayers action, DecisionContext context) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		Objects.requireNonNull(context, "context");
		if (state.phase() == SessionPhase.ACTIVE) return Transition.rejected(state, "Duos cannot be changed during an active session");
		if (state.phase() != SessionPhase.IDLE && action.initialBalanceTicks().isEmpty())
			return Transition.rejected(state, "Pairing after a session has started requires an explicit balance");
		SessionSettings pairingSettings = state.phase() == SessionPhase.IDLE || state.phase() == SessionPhase.ENDED
				? context.nextSessionSettings() : state.settings();
		if (state.duos().values().stream().anyMatch(duo -> duo.remainingTicks() > pairingSettings.maximumBalanceTicks()))
			return Transition.rejected(state, "An existing duo balance exceeds the next session maximum");
		List<UUID> candidates = new java.util.ArrayList<>(action.playerIds());
		candidates.sort(java.util.Comparator.comparing(UUID::toString));
		for (UUID candidate : candidates) {
			if (state.duos().values().stream().anyMatch(duo -> duo.playerA().equals(candidate) || duo.playerB().equals(candidate)))
				return Transition.rejected(state, "Every selected player must be unpaired");
		}
		int pairCount = candidates.size() / 2;
		if (pairCount == 0) return Transition.noChange(state, "At least two unpaired online players are required");
		long initialBalance = action.initialBalanceTicks().orElse(pairingSettings.initialBalanceTicks());
		if (initialBalance < 0 || initialBalance > pairingSettings.maximumBalanceTicks())
			return Transition.rejected(state, "Initial balance must be within the configured maximum");
		java.util.Collections.shuffle(candidates, new java.util.Random(action.operationId().getMostSignificantBits()
				^ action.operationId().getLeastSignificantBits()));
		Map<UUID, Duo> duos = new HashMap<>(state.duos());
		for (int index = 0; index + 1 < candidates.size(); index += 2) {
			UUID playerA = candidates.get(index);
			UUID playerB = candidates.get(index + 1);
			String pairKey = "sessioncore-auto-pair:" + action.operationId() + ":" + playerA + ":" + playerB;
			UUID duoId = UUID.nameUUIDFromBytes(pairKey.getBytes(java.nio.charset.StandardCharsets.UTF_8));
			if (duos.containsKey(duoId)) return Transition.rejected(state, "Generated duo ID is already in use; retry the command");
			duos.put(duoId, new Duo(duoId, playerA, playerB, initialBalance));
		}
		long revision;
		try { revision = Math.incrementExact(state.revision()); }
		catch (ArithmeticException overflow) { return Transition.rejected(state, "Revision cannot be incremented"); }
		GameState paired = new GameState(revision, state.phase(), state.sessionNumber(), pairingSettings, duos,
				state.taskAssignmentsByDuo(), state.noticesByPlayer(), state.pendingPartnerDeaths(), state.roleAssignment());
		return Transition.accepted(paired, "Automatically paired " + pairCount + " duo(s); "
				+ (candidates.size() % 2 == 0 ? "no unpaired player remains" : "one player remains unpaired"));
	}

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
				state.taskAssignmentsByDuo(), state.noticesByPlayer(), state.pendingPartnerDeaths(), state.roleAssignment()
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
		EligibilityRules.Snapshot eligibility = EligibilityRules.reconcile(state, state.phase(), duos,
				state.taskAssignmentsByDuo());
		GameState unpaired = new GameState(revision, state.phase(), state.sessionNumber(), state.settings(), eligibility.duos(),
				eligibility.assignments(), state.noticesByPlayer(), state.pendingPartnerDeaths(), eligibility.role());
		return Transition.accepted(unpaired, "Duo unpaired; removed balance " + target.remainingTicks() + " ticks");
	}
}
