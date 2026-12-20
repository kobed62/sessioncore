package com.decalf.sessioncore.application;

import com.decalf.sessioncore.domain.GameState;

import java.util.Objects;
import java.util.Optional;

/** Persistence port owned by the application boundary. */
public interface StateStore {
	LoadResult load();

	CommitResult commit(GameState candidate);

	sealed interface LoadResult permits Missing, Loaded, RecoveryRequired { }

	record Missing() implements LoadResult { }

	record Loaded(GameState state, boolean hasOrphanTemporaryFiles, Optional<String> backupWarning,
			Optional<Long> backupRevision) implements LoadResult {
		public Loaded {
			Objects.requireNonNull(state, "state");
			Objects.requireNonNull(backupWarning, "backupWarning");
			Objects.requireNonNull(backupRevision, "backupRevision");
		}
	}

	record RecoveryRequired(FailureKind kind, String message, Optional<GameState> validBackup,
			boolean hasOrphanTemporaryFiles) implements LoadResult {
		public RecoveryRequired {
			Objects.requireNonNull(kind, "kind");
			Objects.requireNonNull(message, "message");
			Objects.requireNonNull(validBackup, "validBackup");
		}
	}

	enum FailureKind { CORRUPT, UNSUPPORTED_SCHEMA, UNREADABLE, RECOVERY_ARTIFACTS }

	sealed interface CommitResult permits Confirmed, Uncommitted, Uncertain { }

	record Confirmed(GameState state) implements CommitResult {
		public Confirmed { Objects.requireNonNull(state, "state"); }
	}

	record Uncommitted(String reason) implements CommitResult {
		public Uncommitted { Objects.requireNonNull(reason, "reason"); }
	}

	record Uncertain(String reason, Optional<GameState> observedState) implements CommitResult {
		public Uncertain {
			Objects.requireNonNull(reason, "reason");
			Objects.requireNonNull(observedState, "observedState");
		}
	}
}
