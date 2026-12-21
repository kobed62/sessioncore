package com.decalf.sessioncore.domain;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.nio.charset.StandardCharsets;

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
		boolean tierCrossed = false;
		List<PlannedEffect> effects = new ArrayList<>();
		for (Duo duo : state.duos().values()) {
			if (duo.remainingTicks() == 0 || (!state.settings().tickOfflineDuos()
					&& !onlinePlayers.contains(duo.playerA()) && !onlinePlayers.contains(duo.playerB()))) continue;

			long nextTicks = Math.max(0, duo.remainingTicks() - 1);
			if (nextTicks == duo.remainingTicks()) continue;
			if (changedDuos == null) changedDuos = new HashMap<>(state.duos());
			changedDuos.put(duo.id(), new Duo(duo.id(), duo.playerA(), duo.playerB(), nextTicks));
			tierCrossed |= LifeTierRules.derive(duo.remainingTicks(), state.settings())
					!= LifeTierRules.derive(nextTicks, state.settings());
			if (nextTicks == 0) {
				for (UUID playerId : List.of(duo.playerA(), duo.playerB())) {
					if (!onlinePlayers.contains(playerId)) continue;
					UUID eventId = UUID.nameUUIDFromBytes(("clock-elimination:" + state.sessionNumber() + ":"
							+ revision + ":" + duo.id() + ":" + playerId).getBytes(StandardCharsets.UTF_8));
					effects.add(new PlannedEffect.EliminationLightning(eventId, playerId));
				}
			}
		}
		if (changedDuos == null) return Transition.noChange(state, "No eligible duo clock changed");

		EligibilityRules.Snapshot eligibility = EligibilityRules.reconcile(state, state.phase(), changedDuos,
				state.taskAssignmentsByDuo());
		GameState next = new GameState(revision, state.phase(), state.sessionNumber(), state.settings(), changedDuos,
				eligibility.assignments(), state.noticesByPlayer(), state.pendingPartnerDeaths(), eligibility.role());
		if (!effects.isEmpty()) return Transition.accepted(next, "Clock reached zero; elimination lightning triggered", effects);
		return tierCrossed ? Transition.accepted(next, "Clock advanced across a life tier") : Transition.dirty(next, "Clock advanced");
	}
}
