package com.decalf.sessioncore.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ClockRulesTest {
	private static final UUID DUO_ID = UUID.randomUUID();
	private static final UUID PLAYER_A = UUID.randomUUID();
	private static final UUID PLAYER_B = UUID.randomUUID();
	private static final SessionSettings SETTINGS = SessionSettings.fromSeconds(4, 10, 4, 2, 1, false,
			EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN);
	private final GameEngine engine = new GameEngine();

	@Test
	void derivesExactTierBoundariesAndRejectsOutOfBoundsBalances() {
		assertEquals(LifeTier.GREEN, LifeTierRules.derive(81, SETTINGS));
		assertEquals(LifeTier.YELLOW, LifeTierRules.derive(80, SETTINGS));
		assertEquals(LifeTier.YELLOW, LifeTierRules.derive(41, SETTINGS));
		assertEquals(LifeTier.RED, LifeTierRules.derive(40, SETTINGS));
		assertEquals(LifeTier.RED, LifeTierRules.derive(1, SETTINGS));
		assertEquals(LifeTier.ELIMINATED, LifeTierRules.derive(0, SETTINGS));
		assertThrows(IllegalArgumentException.class, () -> LifeTierRules.derive(201, SETTINGS));
		assertThrows(IllegalArgumentException.class, () -> LifeTierRules.derive(-1, SETTINGS));
	}

	@Test
	void advancesOneTickForAnyOnlinePartnerAndSkipsFullyOfflineDuosByDefault() {
		GameState initial = state(100, SETTINGS, SessionPhase.ACTIVE);
		Transition online = engine.apply(initial, new GameAction.AdvanceTick(Set.of(PLAYER_A)),
				DecisionContext.usingCurrentSettings(initial));
		assertEquals(99, online.state().duos().get(DUO_ID).remainingTicks());
		assertFalse(online.requiresCommit());

		Transition offline = engine.apply(initial, new GameAction.AdvanceTick(Set.of()),
				DecisionContext.usingCurrentSettings(initial));
		assertEquals(Transition.Outcome.NO_CHANGE, offline.outcome());
		assertEquals(initial, offline.state());
	}

	@Test
	void offlinePolicyTicksFullyOfflineDuosAndInactivePhasesNeverTick() {
		SessionSettings offlineEnabled = new SessionSettings(SETTINGS.initialBalanceTicks(), SETTINGS.maximumBalanceTicks(),
				SETTINGS.greenThresholdTicks(), SETTINGS.yellowThresholdTicks(), SETTINGS.deathPenaltyTicks(), true,
				SETTINGS.eliminationPolicy(), SETTINGS.roleKind());
		GameState active = state(100, offlineEnabled, SessionPhase.ACTIVE);
		Transition offline = engine.apply(active, new GameAction.AdvanceTick(Set.of()), DecisionContext.usingCurrentSettings(active));
		assertEquals(99, offline.state().duos().get(DUO_ID).remainingTicks());

		GameState paused = state(100, offlineEnabled, SessionPhase.PAUSED);
		Transition pausedTick = engine.apply(paused, new GameAction.AdvanceTick(Set.of()), DecisionContext.usingCurrentSettings(paused));
		assertEquals(Transition.Outcome.NO_CHANGE, pausedTick.outcome());
		assertEquals(paused, pausedTick.state());
	}

	@Test
	void tickIsDirtyUntilAThresholdOrZeroCrossingRequiresCriticalCommit() {
		GameState ordinary = state(90, SETTINGS, SessionPhase.ACTIVE);
		Transition ordinaryTick = engine.apply(ordinary, new GameAction.AdvanceTick(Set.of(PLAYER_A)),
				DecisionContext.usingCurrentSettings(ordinary));
		assertEquals(Transition.Outcome.ACCEPTED, ordinaryTick.outcome());
		assertFalse(ordinaryTick.requiresCommit());
		assertEquals(89, ordinaryTick.state().duos().get(DUO_ID).remainingTicks());

		GameState boundary = state(81, SETTINGS, SessionPhase.ACTIVE);
		Transition crossing = engine.apply(boundary, new GameAction.AdvanceTick(Set.of(PLAYER_B)),
				DecisionContext.usingCurrentSettings(boundary));
		assertTrue(crossing.requiresCommit());
		assertEquals(80, crossing.state().duos().get(DUO_ID).remainingTicks());
		assertEquals(LifeTier.YELLOW, LifeTierRules.derive(crossing.state().duos().get(DUO_ID).remainingTicks(), SETTINGS));
	}

	@Test
	void pauseAndResumePreserveFractionalSecondBalanceWithoutPausedTickLoss() {
		GameState active = state(21, SETTINGS, SessionPhase.ACTIVE);
		GameState afterTick = engine.apply(active, new GameAction.AdvanceTick(Set.of(PLAYER_A)),
				DecisionContext.usingCurrentSettings(active)).state();
		assertEquals(20, afterTick.duos().get(DUO_ID).remainingTicks());
		GameState paused = engine.apply(afterTick, new GameAction.PauseSession(),
				DecisionContext.usingCurrentSettings(afterTick)).state();
		Transition pausedTick = engine.apply(paused, new GameAction.AdvanceTick(Set.of(PLAYER_A)),
				DecisionContext.usingCurrentSettings(paused));
		assertEquals(paused, pausedTick.state());
		GameState resumed = engine.apply(paused, new GameAction.ResumeSession(),
				DecisionContext.usingCurrentSettings(paused)).state();
		GameState resumedTick = engine.apply(resumed, new GameAction.AdvanceTick(Set.of(PLAYER_A)),
				DecisionContext.usingCurrentSettings(resumed)).state();
		assertEquals(19, resumedTick.duos().get(DUO_ID).remainingTicks());
	}

	@Test
	void zeroIsClampedAndAlreadyEmptyClockIsANoOp() {
		GameState oneTick = state(1, SETTINGS, SessionPhase.ACTIVE);
		Transition zero = engine.apply(oneTick, new GameAction.AdvanceTick(Set.of(PLAYER_A)), DecisionContext.usingCurrentSettings(oneTick));
		assertEquals(0, zero.state().duos().get(DUO_ID).remainingTicks());
		assertTrue(zero.requiresCommit());
		PlannedEffect.EliminationLightning lightning = assertInstanceOf(
				PlannedEffect.EliminationLightning.class, zero.effects().getFirst());
		assertEquals(PLAYER_A, lightning.playerId());
		assertEquals(1, zero.effects().size());
		GameState empty = zero.state();
		Transition noOp = engine.apply(empty, new GameAction.AdvanceTick(Set.of(PLAYER_A)), DecisionContext.usingCurrentSettings(empty));
		assertEquals(Transition.Outcome.NO_CHANGE, noOp.outcome());
		assertEquals(empty, noOp.state());
	}

	@Test
	void clockExpiryPlansOneStrikeForEachOnlineDuoMember() {
		GameState oneTick = state(1, SETTINGS, SessionPhase.ACTIVE);
		Transition zero = engine.apply(oneTick, new GameAction.AdvanceTick(Set.of(PLAYER_A, PLAYER_B)),
				DecisionContext.usingCurrentSettings(oneTick));
		assertEquals(Set.of(PLAYER_A, PLAYER_B), zero.effects().stream()
				.map(PlannedEffect.EliminationLightning.class::cast)
				.map(PlannedEffect.EliminationLightning::playerId).collect(java.util.stream.Collectors.toSet()));
	}

	private static GameState state(long balance, SessionSettings settings, SessionPhase phase) {
		return GameState.create(0, phase, phase == SessionPhase.IDLE ? 0 : 1, settings,
				List.of(new Duo(DUO_ID, PLAYER_A, PLAYER_B, balance)));
	}
}
