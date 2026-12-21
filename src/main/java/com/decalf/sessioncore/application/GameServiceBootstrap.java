package com.decalf.sessioncore.application;

import com.decalf.sessioncore.domain.GameEngine;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.SessionSettings;

import java.util.Objects;
import java.util.Optional;

/** Loads one world's state and makes it safe for this process to begin gameplay. */
public final class GameServiceBootstrap {
	private GameServiceBootstrap() { }

	public static Result start(StateStore store, SessionSettings defaultSettings, EffectSink effects, AuditSink audit,
			ThreadAccess threadAccess) {
		Objects.requireNonNull(store, "store");
		Objects.requireNonNull(defaultSettings, "defaultSettings");
		GameState initial;
		Optional<Long> backupRevision = Optional.empty();
		StateStore.LoadResult loaded = store.load();
		if (loaded instanceof StateStore.Missing) {
			initial = GameState.empty(defaultSettings);
			StateStore.CommitResult save = store.commit(initial);
			if (!(save instanceof StateStore.Confirmed confirmed) || !confirmed.state().equals(initial)) {
				return new Blocked("Could not initialize a genuinely new world: " + describe(save), Optional.empty());
			}
		} else if (loaded instanceof StateStore.RecoveryRequired recovery) {
			backupRevision = recovery.validBackup().map(GameState::revision);
			return new Blocked("State recovery required (" + recovery.kind() + "): " + recovery.message(), backupRevision);
		} else {
			StateStore.Loaded valid = (StateStore.Loaded) loaded;
			initial = valid.state();
			backupRevision = valid.backupRevision();
			if (valid.backupWarning().isPresent()) {
				return new Blocked("State loaded, but backup requires inspection: " + valid.backupWarning().orElseThrow(), backupRevision);
			}
		}

		if (initial.phase() == SessionPhase.ACTIVE) {
			GameState paused;
			try {
				paused = new GameState(Math.incrementExact(initial.revision()), SessionPhase.PAUSED,
						initial.sessionNumber(), initial.settings(), initial.duos(), initial.taskAssignmentsByDuo(),
						initial.noticesByPlayer(), initial.pendingPartnerDeaths());
			} catch (RuntimeException invalid) {
				return new Blocked("Could not construct safe PAUSED recovery state: " + invalid.getClass().getSimpleName(), backupRevision);
			}
			StateStore.CommitResult save = store.commit(paused);
			if (!(save instanceof StateStore.Confirmed confirmed) || !confirmed.state().equals(paused)) {
				return new Blocked("Could not commit PAUSED recovery state: " + describe(save), backupRevision);
			}
			initial = paused;
		}
		return new Ready(new GameService(initial, new GameEngine(), store, effects, audit, threadAccess), backupRevision);
	}

	private static String describe(StateStore.CommitResult result) {
		if (result instanceof StateStore.Uncommitted failure) return failure.reason();
		if (result instanceof StateStore.Uncertain failure) return "outcome uncertain: " + failure.reason();
		return "store confirmed a different state";
	}

	public sealed interface Result permits Ready, Blocked { }
	public record Ready(GameService service, Optional<Long> backupRevision) implements Result { }
	public record Blocked(String reason, Optional<Long> backupRevision) implements Result { }
}
