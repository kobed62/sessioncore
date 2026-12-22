package com.decalf.sessioncore.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalLong;
import com.decalf.sessioncore.domain.task.TaskCatalog;
import com.decalf.sessioncore.domain.task.TaskDefinition;
import com.decalf.sessioncore.domain.task.TriggerSpec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameEngineTest {
	private final GameEngine engine = new GameEngine();

	@Test
	void pairsUnassignedPlayersWithExplicitIdAndInitialBalance() {
		SessionSettings nextSettings = settings(200, 1_000, 800, 400);
		GameState initial = GameState.empty(DomainTestFixtures.SETTINGS);

		Transition result = apply(initial, new GameAction.PairPlayers(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B
		), nextSettings);

		assertTrue(result.requiresCommit());
		assertEquals(Transition.Outcome.ACCEPTED, result.outcome());
		assertEquals(1, result.state().revision());
		assertEquals(nextSettings, result.state().settings());
		assertEquals(200, result.state().duos().get(DomainTestFixtures.DUO_ONE).remainingTicks());
		assertEquals(0, initial.duos().size());
	}

	@Test
	void rejectsSelfPairWithoutChangingState() {
		GameState initial = GameState.empty(DomainTestFixtures.SETTINGS);

		Transition result = apply(initial, new GameAction.PairPlayers(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_A
		), DomainTestFixtures.SETTINGS);

		assertRejectedWithoutMutation(initial, result);
	}

	@Test
	void rejectsPlayerAlreadyInAnotherDuoWithoutChangingState() {
		Duo existing = duo(
				DomainTestFixtures.DUO_ONE, DomainTestFixtures.PLAYER_A, DomainTestFixtures.PLAYER_B, 100
		);
		GameState initial = state(0, SessionPhase.IDLE, 0, DomainTestFixtures.SETTINGS, List.of(existing));

		Transition result = apply(initial, new GameAction.PairPlayers(
				DomainTestFixtures.DUO_TWO,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_C
		), DomainTestFixtures.SETTINGS);

		assertRejectedWithoutMutation(initial, result);
	}

	@Test
	void rejectsDuplicateDuoIdWithoutChangingState() {
		Duo existing = duo(
				DomainTestFixtures.DUO_ONE, DomainTestFixtures.PLAYER_A, DomainTestFixtures.PLAYER_B, 100
		);
		GameState initial = state(0, SessionPhase.IDLE, 0, DomainTestFixtures.SETTINGS, List.of(existing));

		Transition result = apply(initial, new GameAction.PairPlayers(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_C,
				DomainTestFixtures.PLAYER_D
		), DomainTestFixtures.SETTINGS);

		assertRejectedWithoutMutation(initial, result);
	}

	@Test
	void rejectsPairingDuringAnActiveSession() {
		GameState active = state(4, SessionPhase.ACTIVE, 1, DomainTestFixtures.SETTINGS, List.of());

		Transition result = apply(active, new GameAction.PairPlayers(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B
		), DomainTestFixtures.SETTINGS);

		assertRejectedWithoutMutation(active, result);
	}

	@Test
	void pairingWhilePausedRequiresAndUsesExplicitBalanceWithPinnedSettings() {
		SessionSettings pinned = settings(300, 2_000, 1_000, 500);
		SessionSettings nextRound = settings(100, 1_000, 800, 400);
		GameState paused = state(2, SessionPhase.PAUSED, 1, pinned, List.of());

		Transition result = apply(paused, new GameAction.PairPlayers(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B,
				OptionalLong.of(300)
		), nextRound);

		assertEquals(Transition.Outcome.ACCEPTED, result.outcome());
		assertEquals(pinned, result.state().settings());
		assertEquals(300, result.state().duos().get(DomainTestFixtures.DUO_ONE).remainingTicks());
	}

	@Test
	void pairingAfterRoundStartRejectsImplicitBalance() {
		GameState ended = state(2, SessionPhase.ENDED, 1, DomainTestFixtures.SETTINGS, List.of());
		Transition result = apply(ended, new GameAction.PairPlayers(
				DomainTestFixtures.DUO_ONE, DomainTestFixtures.PLAYER_A, DomainTestFixtures.PLAYER_B
		), DomainTestFixtures.SETTINGS);
		assertRejectedWithoutMutation(ended, result);
	}

	@Test
	void pairingAfterEndUsesReloadedNextSessionMaximum() {
		SessionSettings old = settings(300, 2_000, 1_000, 500);
		SessionSettings next = settings(100, 1_000, 800, 400);
		GameState ended = state(2, SessionPhase.ENDED, 1, old, List.of());
		Transition accepted = apply(ended, new GameAction.PairPlayers(DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A, DomainTestFixtures.PLAYER_B, OptionalLong.of(900)), next);
		assertEquals(Transition.Outcome.ACCEPTED, accepted.outcome());
		assertEquals(900, accepted.state().duos().get(DomainTestFixtures.DUO_ONE).remainingTicks());
		Transition tooHigh = apply(ended, new GameAction.PairPlayers(DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A, DomainTestFixtures.PLAYER_B, OptionalLong.of(1_100)), next);
		assertEquals(Transition.Outcome.REJECTED, tooHigh.outcome());
	}

	@Test
	void startPinsNextSettingsAndCarriesExistingBalanceForward() {
		SessionSettings nextSettings = settings(200, 600, 500, 300);
		Duo existing = duo(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B,
				550
		);
		GameState initial = state(3, SessionPhase.IDLE, 0, DomainTestFixtures.SETTINGS, List.of(existing));

		Transition result = apply(initial, new GameAction.StartSession(), nextSettings);

		assertEquals(Transition.Outcome.ACCEPTED, result.outcome());
		assertTrue(result.requiresCommit());
		assertEquals(SessionPhase.ACTIVE, result.state().phase());
		assertEquals(1, result.state().sessionNumber());
		assertEquals(4, result.state().revision());
		assertEquals(nextSettings, result.state().settings());
		assertEquals(550, result.state().duos().get(DomainTestFixtures.DUO_ONE).remainingTicks());
		assertTrue(result.state().taskAssignmentsByDuo().isEmpty(), "Session start must leave tasks unassigned");
		assertTrue(result.effects().stream().noneMatch(PlannedEffect.DeliverTaskAssignment.class::isInstance));
		assertNull(result.state().roleAssignment(), "Session start must leave roles undistributed");
		assertTrue(result.effects().stream().noneMatch(PlannedEffect.DeliverRole.class::isInstance));
	}

	@Test
	void startFromEndedIncrementsSessionNumber() {
		Duo existing = duo(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B,
				100
		);
		GameState ended = state(9, SessionPhase.ENDED, 3, DomainTestFixtures.SETTINGS, List.of(existing));

		Transition result = apply(ended, new GameAction.StartSession(), DomainTestFixtures.SETTINGS);

		assertEquals(4, result.state().sessionNumber());
		assertEquals(10, result.state().revision());
	}

	@Test
	void rejectsStartWithNoEligibleDuo() {
		Duo empty = duo(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B,
				0
		);
		GameState initial = state(2, SessionPhase.IDLE, 0, DomainTestFixtures.SETTINGS, List.of(empty));

		Transition result = apply(initial, new GameAction.StartSession(), DomainTestFixtures.SETTINGS);

		assertRejectedWithoutMutation(initial, result);
	}

	@Test
	void rejectsStartWhenExistingBalanceExceedsNextMaximum() {
		Duo existing = duo(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B,
				500
		);
		GameState initial = state(2, SessionPhase.ENDED, 1, DomainTestFixtures.SETTINGS, List.of(existing));

		Transition result = apply(initial, new GameAction.StartSession(), settings(100, 400, 300, 140));

		assertRejectedWithoutMutation(initial, result);
	}

	@Test
	void pauseResumeAndEndAdvanceRevisionOncePerAcceptedTransition() {
		Duo existing = duo(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B,
				100
		);
		GameState initial = state(4, SessionPhase.ACTIVE, 2, DomainTestFixtures.SETTINGS, List.of(existing));

		Transition paused = apply(initial, new GameAction.PauseSession(), DomainTestFixtures.SETTINGS);
		Transition resumed = apply(paused.state(), new GameAction.ResumeSession(), DomainTestFixtures.SETTINGS);
		Transition ended = apply(resumed.state(), new GameAction.EndSession(), DomainTestFixtures.SETTINGS);

		assertEquals(SessionPhase.PAUSED, paused.state().phase());
		assertEquals(5, paused.state().revision());
		assertEquals(SessionPhase.ACTIVE, resumed.state().phase());
		assertEquals(6, resumed.state().revision());
		assertEquals(SessionPhase.ENDED, ended.state().phase());
		assertEquals(7, ended.state().revision());
		assertEquals(100, ended.state().duos().get(DomainTestFixtures.DUO_ONE).remainingTicks());
	}

	@Test
	void rejectsRepeatedOrOutOfOrderSessionTransitions() {
		GameState idle = GameState.empty(DomainTestFixtures.SETTINGS);
		assertRejectedWithoutMutation(idle, apply(idle, new GameAction.PauseSession(), DomainTestFixtures.SETTINGS));
		assertRejectedWithoutMutation(idle, apply(idle, new GameAction.EndSession(), DomainTestFixtures.SETTINGS));

		GameState active = state(1, SessionPhase.ACTIVE, 1, DomainTestFixtures.SETTINGS, List.of());
		assertRejectedWithoutMutation(active, apply(active, new GameAction.StartSession(), DomainTestFixtures.SETTINGS));
		assertRejectedWithoutMutation(active, apply(active, new GameAction.ResumeSession(), DomainTestFixtures.SETTINGS));
	}

	@Test
	void rejectsRevisionOverflowWithoutChangingState() {
		GameState initial = state(Long.MAX_VALUE, SessionPhase.IDLE, 0, DomainTestFixtures.SETTINGS, List.of());

		Transition result = apply(initial, new GameAction.PairPlayers(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B
		), DomainTestFixtures.SETTINGS);

		assertRejectedWithoutMutation(initial, result);
	}

	private Transition apply(GameState state, GameAction action, SessionSettings nextSettings) {
		return engine.apply(state, action, new DecisionContext(nextSettings, new TaskCatalog(List.of(
				new TaskDefinition("test_task", "Test task", "A test assignment", new TriggerSpec.Manual(), 10, 5)
		))));
	}

	private static GameState state(
			long revision,
			SessionPhase phase,
			int sessionNumber,
			SessionSettings settings,
			List<Duo> duos
	) {
		return GameState.create(revision, phase, sessionNumber, settings, duos);
	}

	private static Duo duo(java.util.UUID id, java.util.UUID playerA, java.util.UUID playerB, long remainingTicks) {
		return DomainTestFixtures.duo(id, playerA, playerB, remainingTicks);
	}

	private static SessionSettings settings(long initial, long maximum, long green, long yellow) {
		return new SessionSettings(
				initial, maximum, green, yellow, 20, false, EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN
		);
	}

	private static void assertRejectedWithoutMutation(GameState initial, Transition result) {
		assertEquals(Transition.Outcome.REJECTED, result.outcome());
		assertSame(initial, result.state());
		assertFalse(result.requiresCommit());
	}
}
