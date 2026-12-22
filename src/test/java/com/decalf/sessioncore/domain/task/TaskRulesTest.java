package com.decalf.sessioncore.domain.task;

import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.DecisionContext;
import com.decalf.sessioncore.domain.EliminationPolicy;
import com.decalf.sessioncore.domain.GameAction;
import com.decalf.sessioncore.domain.GameEngine;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.PlannedEffect;
import com.decalf.sessioncore.domain.RoleKind;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.SessionSettings;
import com.decalf.sessioncore.domain.Transition;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TaskRulesTest {
	private static final SessionSettings SETTINGS = SessionSettings.fromSeconds(100, 1_000, 800, 400, 60,
			false, EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN);
	private static final TaskCatalog CATALOG = new TaskCatalog(List.of(
			new TaskDefinition("zeta", "Zeta", "Last candidate", new TriggerSpec.Manual(), 10, 5),
			new TaskDefinition("alpha", "Alpha", "First candidate", new TriggerSpec.PvpKill(2), 20, 10),
			new TaskDefinition("middle", "Middle", "Biome candidate", new TriggerSpec.VisitBiome(Set.of("minecraft:badlands")), 30, 15)
	));
	private static final Duo FIRST = new Duo(UUID.fromString("00000000-0000-0000-0000-000000000001"),
			UUID.randomUUID(), UUID.randomUUID(), 100);
	private static final Duo SECOND = new Duo(UUID.fromString("00000000-0000-0000-0000-000000000002"),
			UUID.randomUUID(), UUID.randomUUID(), 200);
	private static final Duo ELIMINATED = new Duo(UUID.fromString("00000000-0000-0000-0000-000000000003"),
			UUID.randomUUID(), UUID.randomUUID(), 0);

	@Test
	void assignmentIsStableAcrossDuoAndCatalogMapOrdering() {
		TaskRules rules = new TaskRules();
		Map<UUID, TaskAssignment> first = rules.assign(4, List.of(FIRST, SECOND), CATALOG);
		TaskCatalog reversedCatalog = new TaskCatalog(List.of(CATALOG.definitions().get(2), CATALOG.definitions().get(1),
				CATALOG.definitions().get(0)));
		Map<UUID, TaskAssignment> reversed = rules.assign(4, List.of(SECOND, FIRST), reversedCatalog);
		assertEquals(first, reversed);
		assertEquals(2, first.size());
		assertTrue(first.values().stream().allMatch(task -> task.sessionNumber() == 4
				&& task.status() == TaskStatus.PENDING && task.progress() == 0));
	}

	@Test
	void sessionStartLeavesTasksUnassignedUntilExplicitDistribution() {
		GameState initial = GameState.create(7, SessionPhase.IDLE, 0, SETTINGS, List.of(FIRST, SECOND, ELIMINATED));
		Transition started = new GameEngine().apply(initial, new GameAction.StartSession(), new DecisionContext(SETTINGS, CATALOG));

		assertEquals(Transition.Outcome.ACCEPTED, started.outcome());
		assertTrue(started.requiresCommit());
		assertTrue(started.state().taskAssignmentsByDuo().isEmpty());
		assertTrue(started.effects().isEmpty());

		Transition distributed = new GameEngine().apply(started.state(), new GameAction.DistributeTasks(),
				new DecisionContext(SETTINGS, CATALOG));
		assertEquals(2, distributed.state().taskAssignmentsByDuo().size());
		assertFalse(distributed.state().taskAssignmentsByDuo().containsKey(ELIMINATED.id()));
		assertEquals(2, distributed.effects().size());
		assertTrue(distributed.effects().stream().allMatch(PlannedEffect.DeliverTaskAssignment.class::isInstance));
		for (PlannedEffect effect : distributed.effects()) {
			PlannedEffect.DeliverTaskAssignment delivery = (PlannedEffect.DeliverTaskAssignment) effect;
			Duo recipientDuo = initial.duos().get(delivery.duoId());
			assertEquals(Set.of(recipientDuo.playerA(), recipientDuo.playerB()), Set.of(delivery.playerA(), delivery.playerB()));
		}
		assertEquals(9, distributed.state().revision());
		Transition repeated = new GameEngine().apply(distributed.state(), new GameAction.DistributeTasks(),
				new DecisionContext(SETTINGS, CATALOG));
		assertEquals(Transition.Outcome.NO_CHANGE, repeated.outcome());
		assertEquals(distributed.state(), repeated.state());
	}

	@Test
	void pauseAndResumePreserveAssignedTaskIdsDefinitionsAndProgress() {
		GameState initial = GameState.create(0, SessionPhase.IDLE, 0, SETTINGS, List.of(FIRST));
		GameEngine engine = new GameEngine();
		GameState started = startAndDistribute(engine, initial);
		Map<UUID, TaskAssignment> assignments = started.taskAssignmentsByDuo();
		GameState paused = engine.apply(started, new GameAction.PauseSession(), DecisionContext.usingCurrentSettings(started)).state();
		GameState resumed = engine.apply(paused, new GameAction.ResumeSession(), DecisionContext.usingCurrentSettings(paused)).state();
		assertEquals(assignments, paused.taskAssignmentsByDuo());
		assertEquals(assignments, resumed.taskAssignmentsByDuo());
	}

	@Test
	void startWithoutCatalogStillBeginsWithNoTasks() {
		GameState initial = GameState.create(1, SessionPhase.IDLE, 0, SETTINGS, List.of(FIRST));
		Transition started = new GameEngine().apply(initial, new GameAction.StartSession(), new DecisionContext(SETTINGS));
		assertEquals(Transition.Outcome.ACCEPTED, started.outcome());
		assertTrue(started.state().taskAssignmentsByDuo().isEmpty());
		assertTrue(started.effects().isEmpty());
	}

	@Test
	void completionAndFailureApplyOneBoundedDeltaAndRejectStaleOrRepeatedSettlement() {
		GameEngine engine = new GameEngine();
		GameState initial = GameState.create(0, SessionPhase.IDLE, 0, SETTINGS, List.of(FIRST));
		GameState active = startAndDistribute(engine, initial);
		TaskAssignment task = active.taskAssignmentsByDuo().get(FIRST.id());
		GameState completed = engine.apply(active, new GameAction.SettleTask(FIRST.id(), task.id(), TaskOutcome.COMPLETE),
				DecisionContext.usingCurrentSettings(active)).state();
		assertEquals(100 + SessionSettings.secondsToTicks(task.definition().rewardSeconds()), completed.duos().get(FIRST.id()).remainingTicks());
		assertEquals(TaskStatus.COMPLETE, completed.taskAssignmentsByDuo().get(FIRST.id()).status());
		assertEquals(Transition.Outcome.REJECTED, engine.apply(completed,
				new GameAction.SettleTask(FIRST.id(), task.id(), TaskOutcome.COMPLETE), DecisionContext.usingCurrentSettings(completed)).outcome());
		assertEquals(Transition.Outcome.REJECTED, engine.apply(completed,
				new GameAction.SettleTask(FIRST.id(), UUID.randomUUID(), TaskOutcome.FAILED), DecisionContext.usingCurrentSettings(completed)).outcome());
	}

	@Test
	void rerollChangesDefinitionAndIdWithoutChangingTimeAndRejectsSingleDefinitionCatalog() {
		GameEngine engine = new GameEngine();
		GameState active = startAndDistribute(engine, GameState.create(0, SessionPhase.IDLE, 0, SETTINGS, List.of(FIRST)));
		TaskAssignment old = active.taskAssignmentsByDuo().get(FIRST.id());
		Transition rerolled = engine.apply(active, new GameAction.RerollTask(FIRST.id(), old.id(), UUID.randomUUID()),
				new DecisionContext(SETTINGS, CATALOG));
		TaskAssignment replacement = rerolled.state().taskAssignmentsByDuo().get(FIRST.id());
		assertEquals(Transition.Outcome.ACCEPTED, rerolled.outcome());
		assertNotEquals(old.id(), replacement.id());
		assertNotEquals(old.definition().id(), replacement.definition().id());
		assertEquals(0, replacement.progress());
		assertEquals(FIRST.remainingTicks(), rerolled.state().duos().get(FIRST.id()).remainingTicks());
		assertEquals(Transition.Outcome.REJECTED, engine.apply(active,
				new GameAction.RerollTask(FIRST.id(), old.id(), UUID.randomUUID()),
				new DecisionContext(SETTINGS, new TaskCatalog(List.of(old.definition())))).outcome());
	}

	@Test
	void endFailsPendingTaskOnceAndEliminationVoidsIt() {
		GameEngine engine = new GameEngine();
		GameState active = startAndDistribute(engine, GameState.create(0, SessionPhase.IDLE, 0, SETTINGS, List.of(FIRST)));
		TaskAssignment task = active.taskAssignmentsByDuo().get(FIRST.id());
		GameState ended = engine.apply(active, new GameAction.EndSession(), DecisionContext.usingCurrentSettings(active)).state();
		assertEquals(SessionPhase.ENDED, ended.phase());
		assertEquals(TaskStatus.FAILED, ended.taskAssignmentsByDuo().get(FIRST.id()).status());
		assertEquals(com.decalf.sessioncore.domain.TimeRules.subtractTicks(FIRST.remainingTicks(),
				SessionSettings.secondsToTicks(task.definition().penaltySeconds())),
				ended.duos().get(FIRST.id()).remainingTicks());
		GameState fresh = startAndDistribute(engine, GameState.create(0, SessionPhase.IDLE, 0, SETTINGS, List.of(FIRST)));
		Duo nearZero = new Duo(FIRST.id(), FIRST.playerA(), FIRST.playerB(), 1);
		GameState activeNearZero = new GameState(fresh.revision(), fresh.phase(), fresh.sessionNumber(), fresh.settings(),
				Map.of(nearZero.id(), nearZero), fresh.taskAssignmentsByDuo(), fresh.noticesByPlayer(), fresh.pendingPartnerDeaths());
		TaskAssignment pending = activeNearZero.taskAssignmentsByDuo().get(FIRST.id());
		GameState eliminated = engine.apply(activeNearZero, new GameAction.AdjustTime(FIRST.playerA(),
				GameAction.TimeOperation.SUBTRACT, 1), DecisionContext.usingCurrentSettings(activeNearZero)).state();
		assertEquals(TaskStatus.VOIDED, eliminated.taskAssignmentsByDuo().get(FIRST.id()).status());
		assertEquals(TaskStatus.PENDING, pending.status());
	}

	@Test
	void sampledBiomeCompletesForEitherPartnerOnceAndRejectsMismatches() {
		UUID assignmentId = UUID.randomUUID();
		TaskDefinition biomeTask = new TaskDefinition("biome", "Visit", "Visit the badlands", 
				new TriggerSpec.VisitBiome(Set.of("minecraft:badlands")), 5, 0);
		TaskAssignment assignment = new TaskAssignment(assignmentId, FIRST.id(), 1, biomeTask, TaskStatus.PENDING, 0);
		GameState active = new GameState(3, SessionPhase.ACTIVE, 1, SETTINGS, Map.of(FIRST.id(), FIRST),
				Map.of(FIRST.id(), assignment), Map.of(), Map.of());
		Transition mismatch = new GameEngine().apply(active,
				new GameAction.BiomeObserved(FIRST.playerA(), "minecraft:forest"), DecisionContext.usingCurrentSettings(active));
		assertEquals(Transition.Outcome.NO_CHANGE, mismatch.outcome());
		Transition completed = new GameEngine().apply(active,
				new GameAction.BiomeObserved(FIRST.playerB(), "minecraft:badlands"), DecisionContext.usingCurrentSettings(active));
		assertEquals(Transition.Outcome.ACCEPTED, completed.outcome());
		assertEquals(TaskStatus.COMPLETE, completed.state().taskAssignmentsByDuo().get(FIRST.id()).status());
		assertEquals(1, completed.state().taskAssignmentsByDuo().get(FIRST.id()).progress());
		assertEquals(FIRST.remainingTicks() + SessionSettings.secondsToTicks(5),
				completed.state().duos().get(FIRST.id()).remainingTicks());
		Transition repeated = new GameEngine().apply(completed.state(),
				new GameAction.BiomeObserved(FIRST.playerA(), "minecraft:badlands"),
				DecisionContext.usingCurrentSettings(completed.state()));
		assertEquals(Transition.Outcome.NO_CHANGE, repeated.outcome());
		assertEquals(completed.state().duos().get(FIRST.id()).remainingTicks(), repeated.state().duos().get(FIRST.id()).remainingTicks());
	}

	@Test
	void biomeObservationDoesNotProgressWhilePausedOrForEliminatedOrTerminalDuo() {
		TaskDefinition biomeTask = new TaskDefinition("biome", "Visit", "Visit the badlands",
				new TriggerSpec.VisitBiome(Set.of("minecraft:badlands")), 5, 0);
		TaskAssignment pending = new TaskAssignment(UUID.randomUUID(), FIRST.id(), 1, biomeTask, TaskStatus.PENDING, 0);
		GameState active = new GameState(1, SessionPhase.ACTIVE, 1, SETTINGS, Map.of(FIRST.id(), FIRST),
				Map.of(FIRST.id(), pending), Map.of(), Map.of());
		GameEngine engine = new GameEngine();
		GameAction.BiomeObserved observation = new GameAction.BiomeObserved(FIRST.playerA(), "minecraft:badlands");
		GameState paused = new GameState(1, SessionPhase.PAUSED, 1, SETTINGS, active.duos(), active.taskAssignmentsByDuo(), Map.of(), Map.of());
		assertEquals(Transition.Outcome.NO_CHANGE, engine.apply(paused, observation, DecisionContext.usingCurrentSettings(paused)).outcome());
		Duo eliminatedDuo = new Duo(FIRST.id(), FIRST.playerA(), FIRST.playerB(), 0);
		GameState eliminated = new GameState(1, SessionPhase.ACTIVE, 1, SETTINGS, Map.of(FIRST.id(), eliminatedDuo),
				Map.of(FIRST.id(), pending), Map.of(), Map.of());
		assertEquals(Transition.Outcome.NO_CHANGE, engine.apply(eliminated, observation, DecisionContext.usingCurrentSettings(eliminated)).outcome());
		TaskAssignment terminal = new TaskAssignment(pending.id(), pending.duoId(), 1, biomeTask, TaskStatus.FAILED, 0);
		GameState failed = new GameState(1, SessionPhase.ACTIVE, 1, SETTINGS, active.duos(),
				Map.of(FIRST.id(), terminal), Map.of(), Map.of());
		assertEquals(Transition.Outcome.NO_CHANGE, engine.apply(failed, observation, DecisionContext.usingCurrentSettings(failed)).outcome());
		assertThrows(IllegalArgumentException.class, () -> new GameAction.BiomeObserved(FIRST.playerA(), "Badlands"));
	}

	private static GameState startAndDistribute(GameEngine engine, GameState initial) {
		GameState started = engine.apply(initial, new GameAction.StartSession(), new DecisionContext(SETTINGS)).state();
		return engine.apply(started, new GameAction.DistributeTasks(), new DecisionContext(SETTINGS, CATALOG)).state();
	}
}
