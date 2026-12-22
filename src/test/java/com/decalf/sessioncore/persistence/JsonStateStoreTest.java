package com.decalf.sessioncore.persistence;

import com.decalf.sessioncore.application.StateStore;
import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.SessionSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonStateStoreTest {
	@TempDir
	Path temporaryDirectory;

	@Test
	void distinguishesMissingStateFromCorruptState() throws IOException {
		JsonStateStore store = store();
		assertInstanceOf(StateStore.Missing.class, store.load());

		Files.createDirectories(store.statePath().getParent());
		Files.writeString(store.statePath(), "not json");
		StateStore.RecoveryRequired result = assertInstanceOf(StateStore.RecoveryRequired.class, store.load());
		assertEquals(StateStore.FailureKind.CORRUPT, result.kind());
	}

	@Test
	void reportsUnsupportedSchemaAndDoesNotTreatItAsMissing() throws IOException {
		JsonStateStore store = store();
		Files.createDirectories(store.statePath().getParent());
		Files.writeString(store.statePath(), "{\"schemaVersion\":99}");

		StateStore.RecoveryRequired result = assertInstanceOf(StateStore.RecoveryRequired.class, store.load());

		assertEquals(StateStore.FailureKind.UNSUPPORTED_SCHEMA, result.kind());
	}

	@Test
	void reportsUnreadableStateSeparately() throws IOException {
		JsonStateStore store = store();
		Files.createDirectories(store.statePath());

		StateStore.RecoveryRequired result = assertInstanceOf(StateStore.RecoveryRequired.class, store.load());

		assertEquals(StateStore.FailureKind.UNREADABLE, result.kind());
	}

	@Test
	void commitsNewStateAndAtomicallyReplacesAnExistingTargetOnThisFilesystem() throws IOException {
		JsonStateStore store = store();
		GameState first = state(0, SessionPhase.IDLE, 0, 100);
		GameState second = state(1, SessionPhase.ACTIVE, 1, 100);

		assertInstanceOf(StateStore.Confirmed.class, store.commit(first));
		assertFalse(Files.exists(store.backupPath()));
		assertInstanceOf(StateStore.Confirmed.class, store.commit(second));

		StateStore.Loaded loaded = assertInstanceOf(StateStore.Loaded.class, store.load());
		assertEquals(second, loaded.state());
		assertEquals(first, new StateCodec().decode(Files.readString(store.backupPath())));
	}

	@Test
	void doesNotSilentlyRestoreAValidBackupWhenCurrentStateIsMissing() {
		JsonStateStore store = store();
		GameState first = state(0, SessionPhase.IDLE, 0, 100);
		GameState second = state(1, SessionPhase.ACTIVE, 1, 100);
		store.commit(first);
		store.commit(second);
		try {
			Files.delete(store.statePath());
		} catch (IOException failure) {
			throw new AssertionError(failure);
		}

		StateStore.RecoveryRequired result = assertInstanceOf(StateStore.RecoveryRequired.class, store.load());

		assertEquals(StateStore.FailureKind.RECOVERY_ARTIFACTS, result.kind());
		assertEquals(Optional.of(first), result.validBackup());
		assertFalse(Files.exists(store.statePath()));
	}

	@Test
	void preservesValidBackupWhenCurrentStateIsCorrupt() throws IOException {
		JsonStateStore store = store();
		GameState first = state(0, SessionPhase.IDLE, 0, 100);
		GameState second = state(1, SessionPhase.ACTIVE, 1, 100);
		store.commit(first);
		store.commit(second);
		byte[] validBackup = Files.readAllBytes(store.backupPath());
		Files.writeString(store.statePath(), "corrupt current state");

		assertInstanceOf(StateStore.Uncommitted.class, store.commit(state(2, SessionPhase.PAUSED, 1, 100)));

		assertArrayEquals(validBackup, Files.readAllBytes(store.backupPath()));
		StateStore.RecoveryRequired loaded = assertInstanceOf(StateStore.RecoveryRequired.class, store.load());
		assertEquals(StateStore.FailureKind.CORRUPT, loaded.kind());
		assertEquals(Optional.of(first), loaded.validBackup());
	}

	@Test
	void preservesOrphanTemporaryFilesAndDoesNotTreatThemAsCommittedState() throws IOException {
		JsonStateStore store = store();
		GameState current = state(0, SessionPhase.IDLE, 0, 100);
		store.commit(current);
		Files.writeString(store.temporaryPath(), "uncommitted candidate");

		StateStore.Loaded loaded = assertInstanceOf(StateStore.Loaded.class, store.load());
		assertEquals(current, loaded.state());
		assertTrue(loaded.hasOrphanTemporaryFiles());
		assertInstanceOf(StateStore.Uncommitted.class, store.commit(state(1, SessionPhase.ACTIVE, 1, 100)));
		assertEquals("uncommitted candidate", Files.readString(store.temporaryPath()));
	}

	@Test
	void injectedFailureBeforeStateReplacementIsKnownUncommitted() throws IOException {
		JsonStateStore ordinaryStore = store();
		GameState current = state(0, SessionPhase.IDLE, 0, 100);
		ordinaryStore.commit(current);
		FaultingOperations operations = new FaultingOperations(new NioStateFileOperations(), Failure.BEFORE_STATE_REPLACE,
				ordinaryStore.statePath());
		JsonStateStore store = new JsonStateStore(temporaryDirectory.resolve("world"), new StateCodec(), operations);
		GameState candidate = state(1, SessionPhase.ACTIVE, 1, 100);

		assertInstanceOf(StateStore.Uncommitted.class, store.commit(candidate));
		assertEquals(current, new StateCodec().decode(Files.readString(store.statePath())));
		assertTrue(Files.exists(store.temporaryPath()));
	}

	@Test
	void injectedFailureAfterStateReplacementIsResolvedByReadingTheCandidate() {
		JsonStateStore ordinaryStore = store();
		ordinaryStore.commit(state(0, SessionPhase.IDLE, 0, 100));
		FaultingOperations operations = new FaultingOperations(new NioStateFileOperations(), Failure.AFTER_STATE_REPLACE,
				ordinaryStore.statePath());
		JsonStateStore store = new JsonStateStore(temporaryDirectory.resolve("world"), new StateCodec(), operations);
		GameState candidate = state(1, SessionPhase.ACTIVE, 1, 100);

		StateStore.Confirmed result = assertInstanceOf(StateStore.Confirmed.class, store.commit(candidate));

		assertEquals(candidate, result.state());
	}

	@Test
	void directorySyncFailureAfterReplacementReturnsUncertain() throws IOException {
		FaultingOperations operations = new FaultingOperations(new NioStateFileOperations(), Failure.DIRECTORY_SYNC, null);
		JsonStateStore store = new JsonStateStore(temporaryDirectory.resolve("world"), new StateCodec(), operations);
		GameState candidate = state(0, SessionPhase.IDLE, 0, 100);

		StateStore.Uncertain result = assertInstanceOf(StateStore.Uncertain.class, store.commit(candidate));

		assertEquals(Optional.of(candidate), result.observedState());
		assertEquals(candidate, new StateCodec().decode(Files.readString(store.statePath())));
	}

	@Test
	void backupPreparationFailureLeavesCurrentStateUntouched() throws IOException {
		JsonStateStore ordinaryStore = store();
		GameState current = state(0, SessionPhase.IDLE, 0, 100);
		ordinaryStore.commit(current);
		FaultingOperations operations = new FaultingOperations(new NioStateFileOperations(), Failure.BACKUP_WRITE,
				ordinaryStore.backupTemporaryPath());
		JsonStateStore faultingStore = new JsonStateStore(temporaryDirectory.resolve("world"), new StateCodec(), operations);

		assertInstanceOf(StateStore.Uncommitted.class,
				faultingStore.commit(state(1, SessionPhase.ACTIVE, 1, 100)));

		assertEquals(current, new StateCodec().decode(Files.readString(ordinaryStore.statePath())));
		assertFalse(Files.exists(ordinaryStore.backupPath()));
	}

	@Test
	void uncertainReplacementWithDifferentDiskStateIsPreservedForOperatorRecovery() throws IOException {
		JsonStateStore ordinaryStore = store();
		GameState current = state(0, SessionPhase.IDLE, 0, 100);
		ordinaryStore.commit(current);
		GameState unrelated = state(2, SessionPhase.PAUSED, 1, 80);
		FaultingOperations operations = new FaultingOperations(new NioStateFileOperations(), Failure.DIFFERENT_STATE,
				ordinaryStore.statePath(), unrelated);
		JsonStateStore faultingStore = new JsonStateStore(temporaryDirectory.resolve("world"), new StateCodec(), operations);

		StateStore.Uncertain result = assertInstanceOf(StateStore.Uncertain.class,
				faultingStore.commit(state(1, SessionPhase.ACTIVE, 1, 100)));

		assertEquals(Optional.of(unrelated), result.observedState());
		assertEquals(unrelated, new StateCodec().decode(Files.readString(ordinaryStore.statePath())));
	}

	private JsonStateStore store() {
		return new JsonStateStore(temporaryDirectory.resolve("world"));
	}

	private static GameState state(long revision, SessionPhase phase, int sessionNumber, long balance) {
		Duo duo = new Duo(
				java.util.UUID.fromString("00000000-0000-0000-0000-000000000001"),
				java.util.UUID.fromString("00000000-0000-0000-0000-000000000011"),
				java.util.UUID.fromString("00000000-0000-0000-0000-000000000012"),
				balance
		);
		return GameState.create(revision, phase, sessionNumber, SessionSettings.defaults(), java.util.List.of(duo));
	}

	private enum Failure {
		BEFORE_STATE_REPLACE,
		AFTER_STATE_REPLACE,
		DIRECTORY_SYNC,
		BACKUP_WRITE,
		DIFFERENT_STATE
	}

	private static final class FaultingOperations implements StateFileOperations {
		private final StateFileOperations delegate;
		private final Failure failure;
		private final Path statePath;
		private final GameState replacementState;
		private boolean failed;

		private FaultingOperations(StateFileOperations delegate, Failure failure, Path statePath) {
			this(delegate, failure, statePath, null);
		}

		private FaultingOperations(StateFileOperations delegate, Failure failure, Path statePath,
				GameState replacementState) {
			this.delegate = delegate;
			this.failure = failure;
			this.statePath = statePath;
			this.replacementState = replacementState;
		}

		@Override
		public boolean exists(Path path) throws IOException {
			return delegate.exists(path);
		}

		@Override
		public byte[] readAllBytes(Path path) throws IOException {
			return delegate.readAllBytes(path);
		}

		@Override
		public void writeAndForce(Path path, byte[] contents) throws IOException {
			if (!failed && failure == Failure.BACKUP_WRITE && path.equals(statePath)) {
				failed = true;
				throw new IOException("injected backup preparation failure");
			}
			delegate.writeAndForce(path, contents);
		}

		@Override
		public void atomicReplace(Path source, Path target) throws IOException {
			if (!failed && failure == Failure.BEFORE_STATE_REPLACE && target.equals(statePath)) {
				failed = true;
				throw new IOException("injected before replacement");
			}
			delegate.atomicReplace(source, target);
			if (!failed && failure == Failure.DIFFERENT_STATE && target.equals(statePath)) {
				failed = true;
				Files.writeString(target, new StateCodec().encode(replacementState));
				throw new IOException("injected competing replacement");
			}
			if (!failed && failure == Failure.AFTER_STATE_REPLACE && target.equals(statePath)) {
				failed = true;
				throw new IOException("injected after replacement");
			}
		}

		@Override
		public void forceDirectory(Path directory) throws IOException {
			if (!failed && failure == Failure.DIRECTORY_SYNC) {
				failed = true;
				throw new IOException("injected directory sync failure");
			}
			delegate.forceDirectory(directory);
		}
	}
}
