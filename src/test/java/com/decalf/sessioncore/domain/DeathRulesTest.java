package com.decalf.sessioncore.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DeathRulesTest {
	private static final UUID DUO_ID = UUID.randomUUID();
	private static final UUID ALICE = UUID.randomUUID();
	private static final UUID BOB = UUID.randomUUID();
	private static final UUID EVENT = UUID.randomUUID();
	private static final SessionSettings SETTINGS = SessionSettings.fromSeconds(4, 10, 4, 2, 1, false,
			EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN);
	private final GameEngine engine = new GameEngine();

	@Test
	void naturalDeathPenalizesOnceAndPlansExactOnlinePartnerEffect() {
		GameState state = active(100);
		GameAction.PlayerDied death = death(state, ALICE, GameAction.DeathOrigin.NATURAL, Set.of(ALICE, BOB));
		Transition result = apply(state, death);

		assertEquals(Transition.Outcome.ACCEPTED, result.outcome());
		assertEquals(80, result.state().duos().get(DUO_ID).remainingTicks());
		assertEquals(1, result.state().revision());
		PlannedEffect.ForcePartnerDeath effect = assertInstanceOf(
				PlannedEffect.ForcePartnerDeath.class, result.effects().getFirst());
		assertEquals(EVENT, effect.eventId());
		assertEquals(DUO_ID, effect.duoId());
		assertEquals(ALICE, effect.victimId());
		assertEquals(BOB, effect.targetId());
	}

	@Test
	void offlinePartnerStillPaysPenaltyWithoutDelayedDeathEffect() {
		GameState state = active(100);
		Transition result = apply(state, death(state, ALICE, GameAction.DeathOrigin.NATURAL, Set.of(ALICE)));
		assertEquals(80, result.state().duos().get(DUO_ID).remainingTicks());
		assertTrue(result.effects().isEmpty());
		assertEquals(EVENT, result.state().pendingPartnerDeaths().get(BOB).eventId());
		assertEquals(ALICE, result.state().pendingPartnerDeaths().get(BOB).victimId());
	}

	@Test
	void penaltyClampsAtZeroAndStillPlansOnlinePartnerDeath() {
		GameState state = active(10);
		Transition result = apply(state, death(state, ALICE, GameAction.DeathOrigin.NATURAL, Set.of(BOB)));
		assertEquals(0, result.state().duos().get(DUO_ID).remainingTicks());
		assertTrue(result.message().contains("10 -> 0 ticks"));
		assertEquals(BOB, assertInstanceOf(PlannedEffect.ForcePartnerDeath.class,
				result.effects().getFirst()).targetId());
	}

	@Test
	void pausedEndedUnpairedEliminatedAndSyntheticDeathsDoNotChangeState() {
		for (SessionPhase phase : List.of(SessionPhase.PAUSED, SessionPhase.ENDED)) {
			GameState state = GameState.create(0, phase, 1, SETTINGS, List.of(new Duo(DUO_ID, ALICE, BOB, 100)));
			assertNoChange(state, death(state, ALICE, GameAction.DeathOrigin.NATURAL, Set.of(ALICE, BOB)));
		}
		GameState active = active(100);
		assertNoChange(active, new GameAction.PlayerDied(EVENT, UUID.randomUUID(), GameAction.DeathCause.FALL,
				Optional.empty(), GameAction.DeathOrigin.NATURAL, Set.of()));
		assertNoChange(active(0), death(active(0), ALICE, GameAction.DeathOrigin.NATURAL, Set.of(BOB)));
		assertNoChange(active, death(active, ALICE, GameAction.DeathOrigin.SESSIONCORE_FORCED, Set.of(BOB)));
		assertEquals(100, active.duos().get(DUO_ID).remainingTicks());
	}

	@Test
	void distinctGenuineEventsInTheSameTickEachApplyTheirOwnPenalty() {
		GameState first = active(100);
		Transition one = apply(first, death(first, ALICE, GameAction.DeathOrigin.NATURAL, Set.of(ALICE, BOB)));
		GameAction.PlayerDied secondFact = new GameAction.PlayerDied(UUID.randomUUID(), BOB,
				GameAction.DeathCause.PLAYER, Optional.of(ALICE), GameAction.DeathOrigin.NATURAL, Set.of());
		Transition two = apply(one.state(), secondFact);
		assertEquals(60, two.state().duos().get(DUO_ID).remainingTicks());
		assertEquals(2, two.state().revision());
		assertEquals(EVENT, assertInstanceOf(PlannedEffect.ForcePartnerDeath.class,
				one.effects().getFirst()).eventId());
	}

	@Test
	void actionCarriesCauseAndReliableAttributionWithoutInventingOne() {
		GameState state = active(100);
		GameAction.PlayerDied fact = new GameAction.PlayerDied(EVENT, ALICE, GameAction.DeathCause.PROJECTILE,
				Optional.of(BOB), GameAction.DeathOrigin.NATURAL, Set.of());
		assertEquals(GameAction.DeathCause.PROJECTILE, fact.cause());
		assertEquals(Optional.of(BOB), fact.creditedPlayerId());
		Transition result = apply(state, new GameAction.PlayerDied(UUID.randomUUID(), ALICE, GameAction.DeathCause.OTHER,
				Optional.empty(), GameAction.DeathOrigin.NATURAL, Set.of()));
		assertEquals(Transition.Outcome.ACCEPTED, result.outcome());
	}

	private static GameState active(long balance) {
		return GameState.create(0, SessionPhase.ACTIVE, 1, SETTINGS, List.of(new Duo(DUO_ID, ALICE, BOB, balance)));
	}

	private static GameAction.PlayerDied death(GameState state, UUID victim, GameAction.DeathOrigin origin,
			Set<UUID> online) {
		return new GameAction.PlayerDied(EVENT, victim, GameAction.DeathCause.FALL,
				Optional.empty(), origin, online);
	}

	private static Transition apply(GameState state, GameAction.PlayerDied action) {
		return new GameEngine().apply(state, action, DecisionContext.usingCurrentSettings(state));
	}

	private static void assertNoChange(GameState state, GameAction.PlayerDied action) {
		Transition result = apply(state, action);
		assertEquals(Transition.Outcome.NO_CHANGE, result.outcome());
		assertSame(state, result.state());
		assertFalse(result.requiresCommit());
		assertTrue(result.effects().isEmpty());
	}
}
