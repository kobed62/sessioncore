package com.decalf.sessioncore.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TimeRulesTest {
	private static final UUID FIRST_DUO = UUID.randomUUID();
	private static final UUID SECOND_DUO = UUID.randomUUID();
	private static final UUID A = UUID.randomUUID();
	private static final UUID B = UUID.randomUUID();
	private static final UUID C = UUID.randomUUID();
	private static final UUID D = UUID.randomUUID();
	private static final UUID E = UUID.randomUUID();
	private static final UUID F = UUID.randomUUID();
	private static final SessionSettings SETTINGS = SessionSettings.fromSeconds(4, 10, 4, 2, 1, false,
			EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN);
	private final GameEngine engine = new GameEngine();

	@Test
	void addClampsAtMaximumAndSubClampsAtZero() {
		GameState state = state(190, 75, SessionPhase.PAUSED);
		Transition added = adjust(state, A, GameAction.TimeOperation.ADD, 100);
		assertEquals(200, added.state().duos().get(FIRST_DUO).remainingTicks());
		assertEquals(75, added.state().duos().get(SECOND_DUO).remainingTicks());

		Transition subtracted = adjust(state, A, GameAction.TimeOperation.SUBTRACT, 100);
		assertEquals(0, subtracted.state().duos().get(FIRST_DUO).remainingTicks());
		assertTrue(subtracted.message().contains("GREEN -> ELIMINATED"));
	}

	@Test
	void setSupportsZeroAndExplicitRevival() {
		GameState state = state(60, 75, SessionPhase.ENDED);
		GameState zero = adjust(state, A, GameAction.TimeOperation.SET, 0).state();
		assertEquals(0, zero.duos().get(FIRST_DUO).remainingTicks());
		GameState revived = adjust(zero, A, GameAction.TimeOperation.ADD, 2).state();
		assertEquals(40, revived.duos().get(FIRST_DUO).remainingTicks());
		assertEquals(LifeTier.RED, LifeTierRules.derive(40, SETTINGS));
	}

	@Test
	void checkedSecondsBoundsAndNoChangeAreHandledWithoutMinting() {
		GameState state = state(60, 75, SessionPhase.IDLE);
		assertEquals(Transition.Outcome.REJECTED, adjust(state, A, GameAction.TimeOperation.SET, 11).outcome());
		assertEquals(Transition.Outcome.REJECTED, adjust(state, A, GameAction.TimeOperation.ADD, Long.MAX_VALUE).outcome());
		assertEquals(Transition.Outcome.REJECTED, adjust(state, A, GameAction.TimeOperation.SUBTRACT, -1).outcome());
		Transition noChange = adjust(state, A, GameAction.TimeOperation.ADD, 0);
		assertEquals(Transition.Outcome.NO_CHANGE, noChange.outcome());
		assertEquals(state, noChange.state());
	}

	@Test
	void timeCorrectionReportsActualBalanceAndTierChange() {
		GameState state = state(81, 75, SessionPhase.ACTIVE);
		Transition result = adjust(state, A, GameAction.TimeOperation.SUBTRACT, 1);
		assertEquals(61, result.state().duos().get(FIRST_DUO).remainingTicks());
		assertTrue(result.message().contains("81 -> 61 ticks"));
		assertTrue(result.message().contains("GREEN -> YELLOW"));
	}

	@Test
	void unpairRemovesWholeDuoOnlyOutsideActiveAndReportsDiscardedBalance() {
		GameState paused = state(60, 75, SessionPhase.PAUSED);
		Transition result = engine.apply(paused, new GameAction.UnpairPlayer(A), DecisionContext.usingCurrentSettings(paused));
		assertEquals(Transition.Outcome.ACCEPTED, result.outcome());
		assertFalse(result.state().duos().containsKey(FIRST_DUO));
		assertEquals(75, result.state().duos().get(SECOND_DUO).remainingTicks());
		assertTrue(result.message().contains("removed balance 60 ticks"));

		GameState active = state(60, 75, SessionPhase.ACTIVE);
		assertEquals(Transition.Outcome.REJECTED,
				engine.apply(active, new GameAction.UnpairPlayer(A), DecisionContext.usingCurrentSettings(active)).outcome());
		assertEquals(Transition.Outcome.REJECTED,
				engine.apply(paused, new GameAction.UnpairPlayer(UUID.randomUUID()), DecisionContext.usingCurrentSettings(paused)).outcome());
	}

	@Test
	void postRoundPairingRequiresExplicitBalanceAndDoesNotResetExistingDuos() {
		GameState ended = state(60, 75, SessionPhase.ENDED);
		Transition rejected = engine.apply(ended, new GameAction.PairPlayers(UUID.randomUUID(), E, F),
				DecisionContext.usingCurrentSettings(ended));
		assertEquals(Transition.Outcome.REJECTED, rejected.outcome());
		assertEquals(ended, rejected.state());

		Transition paired = engine.apply(ended, new GameAction.PairPlayers(UUID.randomUUID(), E, F, OptionalLong.of(90)),
				DecisionContext.usingCurrentSettings(ended));
		assertEquals(Transition.Outcome.ACCEPTED, paired.outcome());
		assertEquals(90, paired.state().duos().values().stream()
				.filter(duo -> duo.playerA().equals(E)).findFirst().orElseThrow().remainingTicks());
		assertEquals(60, paired.state().duos().get(FIRST_DUO).remainingTicks());
		assertEquals(SETTINGS, paired.state().settings());
	}

	private static Transition adjust(GameState state, UUID player, GameAction.TimeOperation operation, long seconds) {
		return new GameEngine().apply(state, new GameAction.AdjustTime(player, operation, seconds),
				DecisionContext.usingCurrentSettings(state));
	}

	private static GameState state(long firstBalance, long secondBalance, SessionPhase phase) {
		return GameState.create(0, phase, phase == SessionPhase.IDLE ? 0 : 1, SETTINGS, List.of(
				new Duo(FIRST_DUO, A, B, firstBalance), new Duo(SECOND_DUO, C, D, secondBalance)));
	}
}
