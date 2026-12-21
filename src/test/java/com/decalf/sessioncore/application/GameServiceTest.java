package com.decalf.sessioncore.application;

import com.decalf.sessioncore.domain.*;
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
		assertEquals(entries.getFirst().after(), service.state());
		assertEquals(1, store.commits);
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
		service.execute(new GameAction.StartSession(), DecisionContext.usingCurrentSettings(initial), ACTOR);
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
		assertTrue(auditEntries.getFirst().actionType().startsWith("AdjustTime:SET:0s:"));
		assertTrue(auditEntries.getFirst().actionType().contains(":balance=80->0:tier="));
		assertEquals(80, auditEntries.getFirst().before().duos().get(DUO).remainingTicks());
		assertEquals(0, auditEntries.getFirst().after().duos().get(DUO).remainingTicks());

		GameService.ActionResult unpair = service.execute(new GameAction.UnpairPlayer(A),
				DecisionContext.usingCurrentSettings(service.state()), ACTOR);
		assertTrue(unpair.committed());
		assertTrue(service.state().duos().isEmpty());
		assertEquals(2, store.commits);
		assertEquals(2, auditEntries.size());
		assertEquals("UnpairPlayer", auditEntries.getLast().actionType());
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
		assertTrue(auditEntries.getFirst().actionType().contains(":victim=" + A));
		assertTrue(auditEntries.getFirst().actionType().contains(":partner=" + B));
		assertTrue(auditEntries.getFirst().actionType().contains(":cause=FALL:penalty=20:balance=100->80"));
		assertEquals(1, auditEntries.getFirst().revision());
		assertNotNull(auditEntries.getFirst().actionId());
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
