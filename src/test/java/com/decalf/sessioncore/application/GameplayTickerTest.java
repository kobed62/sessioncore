package com.decalf.sessioncore.application;

import com.decalf.sessioncore.domain.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class GameplayTickerTest {
	private static final UUID DUO = UUID.randomUUID();
	private static final UUID A = UUID.randomUUID();
	private static final UUID B = UUID.randomUUID();
	private static final SessionSettings DEFAULTS = SessionSettings.defaults();

	@Test
	void admitsTickOnlyForActiveHealthyStateAndConsistentPresencePolicy() {
		GameplayTicker ticker = new GameplayTicker();
		GameService onlineService = service(active(DEFAULTS));
		assertTrue(ticker.tick(onlineService, Set.of(B)).isPresent());
		assertEquals(DEFAULTS.initialBalanceTicks() - 1, onlineService.state().duos().get(DUO).remainingTicks());

		GameService offlineStopped = service(active(DEFAULTS));
		assertTrue(ticker.tick(offlineStopped, Set.of()).isEmpty());
		assertEquals(DEFAULTS.initialBalanceTicks(), offlineStopped.state().duos().get(DUO).remainingTicks());

		SessionSettings tickOffline = new SessionSettings(DEFAULTS.initialBalanceTicks(), DEFAULTS.maximumBalanceTicks(),
				DEFAULTS.greenThresholdTicks(), DEFAULTS.yellowThresholdTicks(), DEFAULTS.deathPenaltyTicks(), true,
				DEFAULTS.eliminationPolicy(), DEFAULTS.roleKind());
		GameService offlineEnabled = service(active(tickOffline));
		assertTrue(ticker.tick(offlineEnabled, Set.of()).isPresent());
		assertEquals(tickOffline.initialBalanceTicks() - 1, offlineEnabled.state().duos().get(DUO).remainingTicks());

		GameService paused = service(GameState.create(0, SessionPhase.PAUSED, 1, DEFAULTS,
				List.of(new Duo(DUO, A, B, DEFAULTS.initialBalanceTicks()))));
		assertTrue(ticker.tick(paused, Set.of(A)).isEmpty());
	}

	private static GameState active(SessionSettings settings) {
		return GameState.create(0, SessionPhase.ACTIVE, 1, settings,
				List.of(new Duo(DUO, A, B, settings.initialBalanceTicks())));
	}

	private static GameService service(GameState state) {
		return new GameService(state, new GameEngine(), new StateStore() {
			@Override public LoadResult load() { return new Missing(); }
			@Override public CommitResult commit(GameState candidate) { return new Confirmed(candidate); }
		}, EffectSink.noop(), AuditSink.noop(), () -> true);
	}
}
