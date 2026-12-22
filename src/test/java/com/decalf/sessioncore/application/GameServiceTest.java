package com.decalf.sessioncore.application;

import com.decalf.sessioncore.domain.*;
import com.decalf.sessioncore.domain.task.TaskCatalog;
import com.decalf.sessioncore.domain.task.TaskDefinition;
import com.decalf.sessioncore.domain.task.TriggerSpec;
import com.decalf.sessioncore.domain.task.TaskAssignment;
import com.decalf.sessioncore.domain.task.TaskStatus;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class GameServiceTest {
	private static final UUID DUO = UUID.randomUUID();
	private static final UUID A = UUID.randomUUID();
	private static final UUID B = UUID.randomUUID();
	private static final UUID ACTOR = UUID.randomUUID();

	@Test
	void commitsBeforePublishingAndApplyingEffectsThenAuditsRevision() {
		FakeStore store = new FakeStore();
		List<String> order = new ArrayList<>();
		List<AuditSink.AuditEntry> entries = new ArrayList<>();
		AtomicReference<GameService> serviceRef = new AtomicReference<>();
		store.onCommit = state -> order.add("save:" + state.revision());
		GameService service = service(initial(), store,
				(action, before, committed) -> { assertEquals(1, serviceRef.get().state().revision()); order.add("effect"); },
				entry -> { entries.add(entry); order.add("audit"); });
		serviceRef.set(service);

		GameService.ActionResult result = service.execute(new GameAction.PairPlayers(DUO, A, B), context(), ACTOR);

		assertTrue(result.committed());
		assertEquals(List.of("save:1", "effect", "audit"), order);
		assertEquals(1, service.state().revision());
		assertEquals(1, entries.getFirst().revision());
		assertEquals(ACTOR, entries.getFirst().actorId());
		assertEquals("DUO_PAIRED", entries.getFirst().action());
		assertEquals("COMMITTED", entries.getFirst().outcome());
		assertFalse(entries.getFirst().details().containsKey("before"));
		assertEquals(service.state().revision(), entries.getFirst().revision());
		assertEquals(1, store.commits);
	}

	@Test
	void rejectsNestedExecutionFromPostCommitEffectWithoutLosingCommittedAction() {
		FakeStore store = new FakeStore();
		List<AuditSink.AuditEntry> auditEntries = new ArrayList<>();
		AtomicReference<GameService> serviceRef = new AtomicReference<>();
		AtomicReference<GameService.ActionResult> nestedResult = new AtomicReference<>();
		EffectSink effects = new EffectSink() {
			@Override public void apply(GameAction action, GameState before, GameState committed) {
				nestedResult.set(serviceRef.get().execute(
						new GameAction.AdjustTime(A, GameAction.TimeOperation.ADD, 1),
						DecisionContext.usingCurrentSettings(committed), ACTOR));
			}
		};
		GameService service = service(initial(), store, effects, auditEntries::add);
		serviceRef.set(service);

		GameService.ActionResult outer = service.execute(new GameAction.PairPlayers(DUO, A, B), context(), ACTOR);

		assertTrue(outer.committed());
		assertEquals(1, outer.state().revision());
		assertNotNull(nestedResult.get());
		assertEquals(Transition.Outcome.REJECTED, nestedResult.get().outcome());
		assertTrue(nestedResult.get().message().contains("Reentrant game action rejected"));
		assertEquals(1, store.commits);
		assertEquals(1, auditEntries.size());
		assertEquals(1, auditEntries.getFirst().revision());
		assertEquals(1, service.state().revision());
	}

	@Test
	void roleDistributionAuditContainsOnlySessionAndRoleCountDetails() {
		UUID duoTwo = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		UUID d = UUID.randomUUID();
		GameState initial = GameState.create(0, SessionPhase.ACTIVE, 1, SessionSettings.defaults(),
				List.of(new Duo(DUO, A, B, SessionSettings.defaults().initialBalanceTicks()),
						new Duo(duoTwo, c, d, SessionSettings.defaults().initialBalanceTicks())));
		List<AuditSink.AuditEntry> auditEntries = new ArrayList<>();
		GameService service = service(initial, new FakeStore(), EffectSink.noop(), auditEntries::add);

		GameService.ActionResult result = service.execute(new GameAction.DistributeRoles(UUID.randomUUID()),
				DecisionContext.usingCurrentSettings(initial), ACTOR);

		assertTrue(result.committed());
		assertEquals("ROLES_DISTRIBUTED", auditEntries.getFirst().action());
		assertEquals(java.util.Map.of("sessionNumber", 1, "roleCount", 4), auditEntries.getFirst().details());
		assertFalse(auditEntries.getFirst().details().containsKey("boogeymanId"));
		assertFalse(auditEntries.getFirst().details().containsKey("societyCodeword"));
	}

	@Test
	void rejectionAndNoChangeDoNotSaveOrRunEffects() {
		FakeStore store = new FakeStore();
		int[] effects = {0};
		GameService service = service(initial(), store, (a, b, c) -> effects[0]++, AuditSink.noop());
		service.execute(new GameAction.PairPlayers(DUO, A, A), context(), ACTOR);
		assertEquals(0, store.commits);
		assertEquals(0, effects[0]);
	}

	@Test
	void knownSaveFailureRetainsCandidateFaultsAndBlocksFurtherMutations() {
		FakeStore store = new FakeStore();
		store.failure = new StateStore.Uncommitted("disk unavailable");
		int[] effects = {0};
		GameService service = service(initial(), store, (a, b, c) -> effects[0]++, AuditSink.noop());

		GameService.ActionResult failed = service.execute(new GameAction.PairPlayers(DUO, A, B), context(), ACTOR);
		assertTrue(failed.runtimeFaulted());
		assertEquals(0, service.state().revision());
		assertEquals(1, failed.pendingCandidate().orElseThrow().revision());
		assertEquals(failed.pendingCandidate(), service.pendingCandidate());
		assertEquals(GameService.RuntimeFault.STORAGE_FAILED, service.fault());
		GameService.ActionResult blocked = service.execute(new GameAction.StartSession(), context(), ACTOR);
		assertFalse(blocked.committed());
		assertEquals(1, store.commits);
		assertEquals(0, effects[0]);
	}

	@Test
	void effectAndAuditFailureCannotRollBackCommittedStateAndAreReported() {
		FakeStore store = new FakeStore();
		GameService service = service(initial(), store, (a, b, c) -> { throw new IllegalStateException("effect failed"); },
				entry -> { throw new IllegalStateException("audit failed"); });
		GameService.ActionResult result = service.execute(new GameAction.PairPlayers(DUO, A, B), context(), ACTOR);
		assertTrue(result.committed());
		assertEquals(1, service.state().revision());
		assertFalse(service.isFaulted());
		assertTrue(result.warning().orElseThrow().contains("audit append failed"));
	}

	@Test
	void enforcesServerThreadForQueriesAndMutations() {
		boolean[] allowed = {false};
		GameService service = new GameService(initial(), new GameEngine(), new FakeStore(), EffectSink.noop(),
				AuditSink.noop(), () -> allowed[0]);
		assertThrows(IllegalStateException.class, service::state);
		allowed[0] = true;
		assertEquals(0, service.state().revision());
	}

	@Test
	void tracksNoncriticalDirtySnapshotSeparatelyFromCommittedState() {
		FakeStore store = new FakeStore();
		GameState initial = initial();
		GameService service = service(initial, store, EffectSink.noop(), AuditSink.noop());
		GameState dirty = GameState.create(0, SessionPhase.IDLE, 0, initial.settings(),
				List.of(new Duo(DUO, A, B, initial.settings().initialBalanceTicks() - 20)));
		service.updateDirty(dirty);
		assertTrue(service.isDirty());
		assertEquals(initial, service.committedState());
		assertEquals(dirty, service.state());
		assertEquals(0, store.commits);
	}

	@Test
	void checkpointAdvancesRevisionOnlyWhenDirtyAndStopDoesNotRewriteCleanState() {
		FakeStore store = new FakeStore();
		GameState initial = initial();
		GameService service = service(initial, store, EffectSink.noop(), AuditSink.noop());
		CheckpointCoordinator checkpoints = new CheckpointCoordinator(service, 60, 10_000);
		assertFalse(checkpoints.onTick(50_000_000_009L).committed());
		service.updateDirty(GameState.create(0, SessionPhase.IDLE, 0, initial.settings(),
				List.of(new Duo(DUO, A, B, initial.settings().initialBalanceTicks() - 20))));
		assertTrue(checkpoints.onTick(60_000_010_000L).committed());
		assertEquals(1, service.state().revision());
		assertEquals(1, store.commits);
		assertFalse(checkpoints.shutdown().committed());
		assertEquals(1, store.commits);
	}

	@Test
	void failedCheckpointFaultsAndShutdownDoesNotOverwriteDisk() {
		FakeStore store = new FakeStore();
		GameState initial = initial();
		GameService service = service(initial, store, EffectSink.noop(), AuditSink.noop());
		service.updateDirty(GameState.create(0, SessionPhase.IDLE, 0, initial.settings(),
				List.of(new Duo(DUO, A, B, initial.settings().initialBalanceTicks() - 20))));
		store.failure = new StateStore.Uncertain("unknown", Optional.empty());
		assertTrue(service.checkpoint().faulted());
		assertTrue(service.pendingCandidate().isPresent());
		assertTrue(service.shutdownSave().faulted());
		assertEquals(1, store.commits);
	}

	@Test
	void retryUsesExactCandidateAndActionIdWithoutReplayingEffects() {
		FakeStore store = new FakeStore();
		List<AuditSink.AuditEntry> auditEntries = new ArrayList<>();
		int[] effects = {0};
		GameService service = service(initial(), store, (a, b, c) -> effects[0]++, auditEntries::add);
		store.failure = new StateStore.Uncommitted("temporary failure");
		service.execute(new GameAction.PairPlayers(DUO, A, B), context(), ACTOR);
		GameState exactCandidate = service.pendingCandidate().orElseThrow();
		assertEquals(0, effects[0]);
		store.failure = null;
		store.loadResult = new StateStore.Loaded(initial(), false, Optional.empty(), Optional.empty());
		assertEquals(GameService.RetryStatus.CONFIRMED, service.retrySave().status());
		assertEquals(exactCandidate, service.state());
		assertEquals(0, effects[0]);
		assertEquals(1, auditEntries.size());
		assertEquals(exactCandidate.revision(), auditEntries.getFirst().revision());
		assertEquals(auditEntries.getFirst().actionId(), service.lastCriticalAction().orElseThrow().actionId());
	}

	@Test
	void uncertainRetryConfirmsCandidateAlreadyOnDiskWithoutWritingAgain() {
		FakeStore store = new FakeStore();
		GameService service = service(initial(), store, EffectSink.noop(), AuditSink.noop());
		store.failure = new StateStore.Uncertain("rename unknown", Optional.empty());
		service.execute(new GameAction.PairPlayers(DUO, A, B), context(), ACTOR);
		GameState candidate = service.pendingCandidate().orElseThrow();
		int writes = store.commits;
		store.loadResult = new StateStore.Loaded(candidate, false, Optional.empty(), Optional.empty());
		assertEquals(GameService.RetryStatus.CONFIRMED, service.retrySave().status());
		assertEquals(writes, store.commits);
		assertEquals(candidate, service.state());
	}

	@Test
	void retryOfAnActiveCandidateCommitsDistinctPausedRecoveryRevision() {
		GameState initial = GameState.create(0, SessionPhase.IDLE, 0, SessionSettings.defaults(),
				List.of(new Duo(DUO, A, B, SessionSettings.defaults().initialBalanceTicks())));
		FakeStore store = new FakeStore();
		GameService service = service(initial, store, EffectSink.noop(), AuditSink.noop());
		store.failure = new StateStore.Uncertain("rename unknown", Optional.empty());
		service.execute(new GameAction.StartSession(), new DecisionContext(initial.settings(), taskCatalog()), ACTOR);
		GameState activeCandidate = service.pendingCandidate().orElseThrow();
		store.failure = null;
		store.loadResult = new StateStore.Loaded(activeCandidate, false, Optional.empty(), Optional.empty());
		assertEquals(GameService.RetryStatus.CONFIRMED, service.retrySave().status());
		assertEquals(SessionPhase.PAUSED, service.state().phase());
		assertEquals(activeCandidate.revision() + 1, service.state().revision());
		assertEquals(activeCandidate.duos(), service.state().duos());
	}

	@Test
	void producerTimeAndUnpairActionsCommitAndAuditActualBeforeAfterSnapshots() {
		SessionSettings settings = SessionSettings.fromSeconds(4, 10, 4, 2, 1, false,
				EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN);
		GameState initial = GameState.create(0, SessionPhase.PAUSED, 1, settings,
				List.of(new Duo(DUO, A, B, 80)));
		FakeStore store = new FakeStore();
		List<AuditSink.AuditEntry> auditEntries = new ArrayList<>();
		GameService service = service(initial, store, EffectSink.noop(), auditEntries::add);
		GameService.ActionResult set = service.execute(new GameAction.AdjustTime(A, GameAction.TimeOperation.SET, 0),
				DecisionContext.usingCurrentSettings(initial), ACTOR);
		assertTrue(set.committed());
		assertEquals(0, service.state().duos().get(DUO).remainingTicks());
		assertEquals(1, auditEntries.size());
		assertEquals("DUO_TIME_CHANGED", auditEntries.getFirst().action());
		assertEquals(80L, auditEntries.getFirst().details().get("previousTicks"));
		assertEquals(0L, auditEntries.getFirst().details().get("newTicks"));

		GameService.ActionResult unpair = service.execute(new GameAction.UnpairPlayer(A),
				DecisionContext.usingCurrentSettings(service.state()), ACTOR);
		assertTrue(unpair.committed());
		assertTrue(service.state().duos().isEmpty());
		assertEquals(2, store.commits);
		assertEquals(2, auditEntries.size());
		assertEquals("DUO_UNPAIRED", auditEntries.getLast().action());
		assertTrue(unpair.message().contains("removed balance 0 ticks"));
	}

	@Test
	void ordinaryClockTickPublishesDirtyStateWithoutImmediateSave() {
		SessionSettings settings = SessionSettings.fromSeconds(4, 10, 4, 2, 1, false,
				EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN);
		GameState initial = GameState.create(0, SessionPhase.ACTIVE, 1, settings,
				List.of(new Duo(DUO, A, B, 90)));
		FakeStore store = new FakeStore();
		GameService service = service(initial, store, EffectSink.noop(), AuditSink.noop());
		GameService.ActionResult result = service.execute(new GameAction.AdvanceTick(java.util.Set.of(A)),
				DecisionContext.usingCurrentSettings(initial), null);
		assertEquals(1, result.state().revision());
		assertEquals(89, result.state().duos().get(DUO).remainingTicks());
		assertFalse(result.committed());
		assertTrue(service.isDirty());
		assertEquals(0, store.commits);
	}

	@Test
	void naturalDeathPlanReachesEffectSinkOnlyAfterCriticalCommit() {
		SessionSettings settings = SessionSettings.fromSeconds(4, 10, 4, 2, 1, false,
				EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN);
		GameState initial = GameState.create(0, SessionPhase.ACTIVE, 1, settings,
				List.of(new Duo(DUO, A, B, 100)));
		FakeStore store = new FakeStore();
		List<PlannedEffect> applied = new ArrayList<>();
		List<AuditSink.AuditEntry> auditEntries = new ArrayList<>();
		EffectSink sink = new EffectSink() {
			@Override public void apply(GameAction action, GameState before, GameState committed) { }
			@Override public void apply(GameAction action, GameState before, GameState committed,
					List<PlannedEffect> plannedEffects) {
				assertEquals(1, store.commits);
				applied.addAll(plannedEffects);
			}
		};
		GameService service = service(initial, store, sink, auditEntries::add);
		GameAction.PlayerDied death = new GameAction.PlayerDied(UUID.randomUUID(), A,
				GameAction.DeathCause.FALL, Optional.empty(), GameAction.DeathOrigin.NATURAL, java.util.Set.of(A, B));
		GameService.ActionResult result = service.execute(death, DecisionContext.usingCurrentSettings(initial), ACTOR);
		assertTrue(result.committed());
		assertEquals(1, applied.size());
		assertInstanceOf(PlannedEffect.ForcePartnerDeath.class, applied.getFirst());
		assertEquals(applied, service.lastCriticalAction().orElseThrow().effects());
		assertEquals("PLAYER_DIED", auditEntries.getFirst().action());
		assertEquals(A.toString(), auditEntries.getFirst().details().get("victimId"));
		assertEquals(B.toString(), auditEntries.getFirst().details().get("partnerId"));
		assertEquals("FALL", auditEntries.getFirst().details().get("cause"));
		assertEquals(20L, auditEntries.getFirst().details().get("penaltyTicks"));
		assertEquals(100L, auditEntries.getFirst().details().get("previousTicks"));
		assertEquals(80L, auditEntries.getFirst().details().get("newTicks"));
		assertEquals(1, auditEntries.getFirst().revision());
		assertNotNull(auditEntries.getFirst().actionId());
	}

	@Test
	void failedAtomicPvpDeathCommitDoesNotPublishVictimPenaltyOrTaskReward() {
		SessionSettings settings = SessionSettings.fromSeconds(4, 10, 4, 2, 1, false,
				EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN);
		UUID victimDuoId = UUID.randomUUID();
		UUID victim = UUID.randomUUID();
		UUID victimPartner = UUID.randomUUID();
		UUID attackerDuoId = UUID.randomUUID();
		UUID attacker = UUID.randomUUID();
		UUID attackerPartner = UUID.randomUUID();
		Duo victimDuo = new Duo(victimDuoId, victim, victimPartner, 100);
		Duo attackerDuo = new Duo(attackerDuoId, attacker, attackerPartner, 100);
		TaskAssignment task = new TaskAssignment(UUID.randomUUID(), attackerDuoId, 1,
				new TaskDefinition("pvp", "PvP", "Win player kills", new TriggerSpec.PvpKill(1), 1, 0), TaskStatus.PENDING, 0);
		GameState initial = new GameState(0, SessionPhase.ACTIVE, 1, settings,
				java.util.Map.of(victimDuoId, victimDuo, attackerDuoId, attackerDuo),
				java.util.Map.of(attackerDuoId, task), java.util.Map.of(), java.util.Map.of());
		FakeStore store = new FakeStore();
		store.failure = new StateStore.Uncommitted("disk unavailable");
		int[] appliedEffects = {0};
		GameService service = service(initial, store, (action, before, committed) -> appliedEffects[0]++, AuditSink.noop());
		GameAction.PlayerDied death = new GameAction.PlayerDied(UUID.randomUUID(), victim, GameAction.DeathCause.PLAYER,
				Optional.of(attacker), GameAction.DeathOrigin.NATURAL, java.util.Set.of());

		GameService.ActionResult result = service.execute(death, DecisionContext.usingCurrentSettings(initial), ACTOR);

		assertTrue(result.runtimeFaulted());
		assertEquals(100, service.state().duos().get(victimDuoId).remainingTicks());
		assertEquals(100, service.state().duos().get(attackerDuoId).remainingTicks());
		assertEquals(0, service.state().taskAssignmentsByDuo().get(attackerDuoId).progress());
		GameState candidate = result.pendingCandidate().orElseThrow();
		assertEquals(80, candidate.duos().get(victimDuoId).remainingTicks());
		assertEquals(120, candidate.duos().get(attackerDuoId).remainingTicks());
		assertEquals(TaskStatus.COMPLETE, candidate.taskAssignmentsByDuo().get(attackerDuoId).status());
		assertEquals(0, appliedEffects[0]);
	}

	@Test
	void failedBiomeTaskCommitDoesNotPublishRewardOrCompletion() {
		SessionSettings settings = SessionSettings.fromSeconds(4, 10, 4, 2, 1, false,
				EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN);
		UUID first = UUID.randomUUID();
		UUID second = UUID.randomUUID();
		TaskAssignment task = new TaskAssignment(UUID.randomUUID(), DUO, 1,
				new TaskDefinition("visit", "Visit", "Visit the badlands",
						new TriggerSpec.VisitBiome(java.util.Set.of("minecraft:badlands")), 1, 0), TaskStatus.PENDING, 0);
		GameState initial = new GameState(0, SessionPhase.ACTIVE, 1, settings,
				java.util.Map.of(DUO, new Duo(DUO, first, second, 100)),
				java.util.Map.of(DUO, task), java.util.Map.of(), java.util.Map.of());
		FakeStore store = new FakeStore();
		store.failure = new StateStore.Uncommitted("disk unavailable");
		GameService service = service(initial, store, EffectSink.noop(), AuditSink.noop());
		GameService.ActionResult result = service.execute(new GameAction.BiomeObserved(first, "minecraft:badlands"),
				DecisionContext.usingCurrentSettings(initial), null);
		assertTrue(result.runtimeFaulted());
		assertEquals(100, service.state().duos().get(DUO).remainingTicks());
		assertEquals(TaskStatus.PENDING, service.state().taskAssignmentsByDuo().get(DUO).status());
		assertEquals(120, result.pendingCandidate().orElseThrow().duos().get(DUO).remainingTicks());
		assertEquals(TaskStatus.COMPLETE, result.pendingCandidate().orElseThrow().taskAssignmentsByDuo().get(DUO).status());
	}

	@Test
	void recoveredDeathRetainsEffectMetadataWithoutReplayingIt() {
		SessionSettings settings = SessionSettings.fromSeconds(4, 10, 4, 2, 1, false,
				EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN);
		GameState initial = GameState.create(0, SessionPhase.ACTIVE, 1, settings,
				List.of(new Duo(DUO, A, B, 100)));
		FakeStore store = new FakeStore();
		int[] applied = {0};
		EffectSink sink = new EffectSink() {
			@Override public void apply(GameAction action, GameState before, GameState committed) { }
			@Override public void apply(GameAction action, GameState before, GameState committed,
					List<PlannedEffect> plannedEffects) { applied[0]++; }
		};
		GameService service = service(initial, store, sink, AuditSink.noop());
		store.failure = new StateStore.Uncertain("commit outcome uncertain", Optional.empty());
		GameAction.PlayerDied death = new GameAction.PlayerDied(UUID.randomUUID(), A,
				GameAction.DeathCause.FALL, Optional.empty(), GameAction.DeathOrigin.NATURAL, java.util.Set.of(B));
		service.execute(death, DecisionContext.usingCurrentSettings(initial), ACTOR);
		GameState candidate = service.pendingCandidate().orElseThrow();
		assertTrue(candidate.pendingPartnerDeaths().containsKey(B));
		assertEquals(0, applied[0]);
		store.failure = null;
		store.loadResult = new StateStore.Loaded(candidate, false, Optional.empty(), Optional.empty());
		assertEquals(GameService.RetryStatus.CONFIRMED, service.retrySave().status());
		assertEquals(0, applied[0]);
		assertEquals(1, service.lastCriticalAction().orElseThrow().effects().size());
		assertTrue(service.state().pendingPartnerDeaths().containsKey(B));
	}

	@Test
	void postCommitDeathEffectFailureKeepsPenaltyCommittedAndReportsWarning() {
		SessionSettings settings = SessionSettings.fromSeconds(4, 10, 4, 2, 1, false,
				EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN);
		GameState initial = GameState.create(0, SessionPhase.ACTIVE, 1, settings,
				List.of(new Duo(DUO, A, B, 100)));
		FakeStore store = new FakeStore();
		EffectSink failingDeathEffect = new EffectSink() {
			@Override public void apply(GameAction action, GameState before, GameState committed) { }
			@Override public void apply(GameAction action, GameState before, GameState committed,
					List<PlannedEffect> plannedEffects) {
				throw new IllegalStateException("injected effect failure");
			}
		};
		GameService service = service(initial, store, failingDeathEffect, AuditSink.noop());
		GameAction.PlayerDied death = new GameAction.PlayerDied(UUID.randomUUID(), A,
				GameAction.DeathCause.FALL, Optional.empty(), GameAction.DeathOrigin.NATURAL, java.util.Set.of(A, B));

		GameService.ActionResult result = service.execute(death, DecisionContext.usingCurrentSettings(initial), ACTOR);

		assertTrue(result.committed());
		assertEquals(1, store.commits);
		assertEquals(80, service.state().duos().get(DUO).remainingTicks());
		assertTrue(result.warning().orElseThrow().contains("effect failed"));
		assertFalse(service.isFaulted());
	}

	@Test
	void lifeTierCrossingTickCommitsCandidateBeforePublishing() {
		SessionSettings settings = SessionSettings.fromSeconds(4, 10, 4, 2, 1, false,
				EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN);
		GameState initial = GameState.create(0, SessionPhase.ACTIVE, 1, settings,
				List.of(new Duo(DUO, A, B, 81)));
		FakeStore store = new FakeStore();
		GameService service = service(initial, store, EffectSink.noop(), AuditSink.noop());
		store.onCommit = candidate -> assertEquals(80, candidate.duos().get(DUO).remainingTicks());
		GameService.ActionResult result = service.execute(new GameAction.AdvanceTick(java.util.Set.of(B)),
				DecisionContext.usingCurrentSettings(initial), null);
		assertTrue(result.committed());
		assertEquals(80, service.state().duos().get(DUO).remainingTicks());
		assertEquals(1, store.commits);
	}

	private static GameService service(GameState initial, FakeStore store, EffectSink effects, AuditSink audit) {
		return new GameService(initial, new GameEngine(), store, effects, audit, () -> true);
	}

	private static GameState initial() { return GameState.empty(SessionSettings.defaults()); }
	private static DecisionContext context() { return DecisionContext.usingCurrentSettings(initial()); }

	private static TaskCatalog taskCatalog() {
		return new TaskCatalog(List.of(new TaskDefinition("test_task", "Test task", "A test assignment",
				new TriggerSpec.Manual(), 10, 5)));
	}

	private static final class FakeStore implements StateStore {
		int commits;
		CommitResult failure;
		LoadResult loadResult = new Missing();
		java.util.function.Consumer<GameState> onCommit = state -> { };
		@Override public LoadResult load() { return loadResult; }
		@Override public CommitResult commit(GameState candidate) {
			commits++;
			onCommit.accept(candidate);
			return failure == null ? new Confirmed(candidate) : failure;
		}
	}
}
