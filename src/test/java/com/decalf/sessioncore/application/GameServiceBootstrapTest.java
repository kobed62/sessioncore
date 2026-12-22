package com.decalf.sessioncore.application;

import com.decalf.sessioncore.domain.*;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class GameServiceBootstrapTest {
	private static final SessionSettings DEFAULTS = SessionSettings.defaults();

	@Test
	void initializesOnlyGenuinelyMissingState() {
		ModelStore store = new ModelStore();
		GameServiceBootstrap.Result result = GameServiceBootstrap.start(store, DEFAULTS, EffectSink.noop(), AuditSink.noop(), () -> true);
		assertInstanceOf(GameServiceBootstrap.Ready.class, result);
		assertEquals(GameState.empty(DEFAULTS), store.current);
		assertEquals(1, store.commits);
	}

	@Test
	void activeStateRestartsPausedWithSameBalancesAndNewRevision() {
		GameState active = GameState.create(8, SessionPhase.ACTIVE, 3, DEFAULTS,
				java.util.List.of(new Duo(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), 1200)));
		ModelStore store = new ModelStore();
		store.current = active;
		store.loadResult = new StateStore.Loaded(active, false, Optional.empty(), Optional.empty());
		GameServiceBootstrap.Ready ready = (GameServiceBootstrap.Ready) GameServiceBootstrap.start(
				store, DEFAULTS, EffectSink.noop(), AuditSink.noop(), () -> true);
		assertEquals(SessionPhase.PAUSED, ready.service().state().phase());
		assertEquals(9, ready.service().state().revision());
		assertEquals(active.duos(), ready.service().state().duos());
		assertEquals(1, store.commits);
	}

	@Test
	void recoveryRequiredBlocksGameplayAndExposesBackupRevision() {
		ModelStore store = new ModelStore();
		store.loadResult = new StateStore.RecoveryRequired(StateStore.FailureKind.CORRUPT, "bad JSON",
				Optional.of(GameState.empty(DEFAULTS)), false);
		GameServiceBootstrap.Blocked blocked = (GameServiceBootstrap.Blocked) GameServiceBootstrap.start(
				store, DEFAULTS, EffectSink.noop(), AuditSink.noop(), () -> true);
		assertEquals(Optional.of(0L), blocked.backupRevision());
		assertEquals(0, store.commits);
	}

	@Test
	void activeRecoveryCommitFailureLeavesStartupBlocked() {
		GameState active = GameState.create(1, SessionPhase.ACTIVE, 1, DEFAULTS, java.util.List.of());
		ModelStore store = new ModelStore();
		store.loadResult = new StateStore.Loaded(active, false, Optional.empty(), Optional.empty());
		store.commitResult = new StateStore.Uncertain("rename outcome unknown", Optional.of(active));
		GameServiceBootstrap.Blocked blocked = (GameServiceBootstrap.Blocked) GameServiceBootstrap.start(
				store, DEFAULTS, EffectSink.noop(), AuditSink.noop(), () -> true);
		assertTrue(blocked.reason().contains("safe recovered state"));
		assertEquals(1, store.commits);
	}

	private static final class ModelStore implements StateStore {
		GameState current;
		LoadResult loadResult = new Missing();
		CommitResult commitResult;
		int commits;
		@Override public LoadResult load() { return loadResult; }
		@Override public CommitResult commit(GameState candidate) {
			commits++;
			if (commitResult != null) return commitResult;
			current = candidate;
			loadResult = new Loaded(candidate, false, Optional.empty(), Optional.empty());
			return new Confirmed(candidate);
		}
	}
}
