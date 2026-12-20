package com.decalf.sessioncore.application;

import com.decalf.sessioncore.domain.DecisionContext;
import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.GameAction;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.SessionPhase;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Admits one game tick only when an ACTIVE, healthy state has an eligible positive-balance duo. */
public final class GameplayTicker {
	public Optional<GameService.ActionResult> tick(GameService service, Set<UUID> onlinePlayers) {
		Objects.requireNonNull(service, "service");
		Set<UUID> online = Set.copyOf(Objects.requireNonNull(onlinePlayers, "onlinePlayers"));
		if (service.isFaulted()) return Optional.empty();
		GameState state = service.state();
		if (state.phase() != SessionPhase.ACTIVE || !hasEligibleDuo(state, online)) return Optional.empty();
		return Optional.of(service.execute(new GameAction.AdvanceTick(online),
				DecisionContext.usingCurrentSettings(state), null));
	}

	private static boolean hasEligibleDuo(GameState state, Set<UUID> onlinePlayers) {
		for (Duo duo : state.duos().values()) {
			if (duo.remainingTicks() > 0 && (state.settings().tickOfflineDuos()
					|| onlinePlayers.contains(duo.playerA()) || onlinePlayers.contains(duo.playerB()))) return true;
		}
		return false;
	}
}
