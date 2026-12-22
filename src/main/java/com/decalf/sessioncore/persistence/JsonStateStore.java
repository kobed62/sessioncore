package com.decalf.sessioncore.persistence;

import com.decalf.sessioncore.application.StateStore;
import com.decalf.sessioncore.domain.GameState;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

public final class JsonStateStore implements StateStore {
	private static final System.Logger LOGGER = System.getLogger(JsonStateStore.class.getName());
	private static final long SLOW_COMMIT_NANOS = 50_000_000L;
	private final Path directory;
	private final Path statePath;
	private final Path backupPath;
	private final Path temporaryPath;
	private final Path backupTemporaryPath;
	private final StateCodec codec;
	private final StateFileOperations files;

	public JsonStateStore(Path worldRoot) {
		this(worldRoot, new StateCodec(), new NioStateFileOperations());
	}

	JsonStateStore(Path worldRoot, StateCodec codec, StateFileOperations files) {
		Path normalizedWorldRoot = Objects.requireNonNull(worldRoot, "worldRoot").toAbsolutePath().normalize();
		this.directory = normalizedWorldRoot.resolve("sessioncore");
		this.statePath = directory.resolve("state.json");
		this.backupPath = directory.resolve("state.json.bak");
		this.temporaryPath = directory.resolve("state.json.tmp");
		this.backupTemporaryPath = directory.resolve("state.json.bak.tmp");
		this.codec = Objects.requireNonNull(codec, "codec");
		this.files = Objects.requireNonNull(files, "files");
	}

	public Path statePath() {
		return statePath;
	}

	public Path backupPath() {
		return backupPath;
	}

	public Path temporaryPath() {
		return temporaryPath;
	}

	public Path backupTemporaryPath() {
		return backupTemporaryPath;
	}

	@Override
	public LoadResult load() {
		boolean stateExists;
		try {
			stateExists = files.exists(statePath);
		} catch (IOException failure) {
			return new RecoveryRequired(
					FailureKind.UNREADABLE,
					"Could not inspect " + statePath + ": " + failure.getMessage(),
					inspectBackup().state(),
					true
			);
		}
		boolean temporaryFiles = hasTemporaryFiles();
		if (!stateExists) {
			BackupInspection backup = inspectBackup();
			if (backup.state().isEmpty() && backup.warning().isEmpty() && !temporaryFiles) {
				return new Missing();
			}
			return new RecoveryRequired(
					FailureKind.RECOVERY_ARTIFACTS,
					"Current state is missing while backup or temporary recovery files exist; no file was restored automatically"
							+ backup.warningSuffix(),
					backup.state(),
					temporaryFiles
			);
		}

		GameState current;
		try {
			current = codec.decode(new String(files.readAllBytes(statePath), StandardCharsets.UTF_8));
		} catch (IOException failure) {
			BackupInspection backup = inspectBackup();
			return new RecoveryRequired(
					FailureKind.UNREADABLE,
					"Could not read " + statePath + ": " + failure.getMessage() + backup.warningSuffix(),
					backup.state(),
					temporaryFiles
			);
		} catch (StateCodecException failure) {
			BackupInspection backup = inspectBackup();
			FailureKind kind = switch (failure.kind()) {
				case MALFORMED, INVALID_STATE -> FailureKind.CORRUPT;
				case UNSUPPORTED_SCHEMA -> FailureKind.UNSUPPORTED_SCHEMA;
			};
			return new RecoveryRequired(
					kind,
					"Invalid " + statePath + " at " + failure.field() + ": " + failure.getMessage()
							+ backup.warningSuffix(),
					backup.state(),
					temporaryFiles
			);
		}

		BackupInspection backup = inspectBackup();
		if (backup.state().isPresent()) {
			GameState backupState = backup.state().orElseThrow();
			if (backupState.revision() > current.revision()
					|| (backupState.revision() == current.revision() && !backupState.equals(current))) {
				return new RecoveryRequired(
						FailureKind.RECOVERY_ARTIFACTS,
						"Valid backup revision " + backupState.revision()
								+ " conflicts with current revision " + current.revision(),
						backup.state(),
						temporaryFiles
				);
			}
		}
		return new Loaded(current, temporaryFiles, backup.warning(), backup.state().map(GameState::revision));
	}

	@Override
	public CommitResult commit(GameState candidate) {
		long startedAt = System.nanoTime();
		try {
			return commitInternal(candidate);
		} finally {
			long elapsed = System.nanoTime() - startedAt;
			if (elapsed > SLOW_COMMIT_NANOS) {
				LOGGER.log(System.Logger.Level.WARNING,
						"SessionCore state commit took {0} ms (threshold {1} ms); includes backup and force operations",
						elapsed / 1_000_000.0, SLOW_COMMIT_NANOS / 1_000_000L);
			}
		}
	}

	private CommitResult commitInternal(GameState candidate) {
		Objects.requireNonNull(candidate, "candidate");
		byte[] candidateBytes;
		try {
			candidateBytes = codec.encode(candidate).getBytes(StandardCharsets.UTF_8);
		} catch (RuntimeException failure) {
			return new Uncommitted("Candidate state could not be encoded: " + failure.getMessage());
		}

		try {
			Files.createDirectories(directory);
		} catch (IOException failure) {
			return new Uncommitted("Could not create state directory " + directory + ": " + failure.getMessage());
		}

		GameState current = null;
		byte[] currentBytes = null;
		boolean stateExists;
		try {
			stateExists = files.exists(statePath);
		} catch (IOException failure) {
			return new Uncommitted("Could not inspect current state: " + failure.getMessage());
		}
		if (stateExists) {
			try {
				currentBytes = files.readAllBytes(statePath);
				current = codec.decode(new String(currentBytes, StandardCharsets.UTF_8));
			} catch (IOException | StateCodecException failure) {
				return new Uncommitted("Existing state cannot be validated; it was preserved: " + failure.getMessage());
			}
			if (candidate.revision() < current.revision()) {
				return new Uncommitted("Candidate revision is older than the current state");
			}
			if (candidate.revision() == current.revision()) {
				return candidate.equals(current)
						? new Confirmed(current)
						: new Uncommitted("Different state content cannot reuse the current revision");
			}
		} else {
			try {
				if (files.exists(backupPath)) {
					return new Uncommitted("Current state is missing while a backup exists; explicit recovery is required");
				}
			} catch (IOException failure) {
				return new Uncommitted("Could not inspect backup before first commit: " + failure.getMessage());
			}
		}

		BackupInspection backup = inspectBackup();
		if (current != null && backup.state().isPresent()) {
			GameState backupState = backup.state().orElseThrow();
			if (backupState.revision() > current.revision()
					|| (backupState.revision() == current.revision() && !backupState.equals(current))) {
				return new Uncommitted("A newer or conflicting valid backup exists; it was preserved");
			}
		}
		if (current != null && backup.warning().isPresent()
				&& backup.warning().orElseThrow().startsWith("unreadable:")) {
			return new Uncommitted("Existing backup cannot be inspected; it was preserved");
		}

		TemporaryRead existingStateTemporary = readExistingTemporary(temporaryPath);
		if (existingStateTemporary.exists() && (!existingStateTemporary.readable()
				|| !Arrays.equals(existingStateTemporary.contents(), candidateBytes))) {
			return new Uncommitted("A different state temporary file exists and was preserved");
		}
		TemporaryRead existingBackupTemporary = readExistingTemporary(backupTemporaryPath);
		if (existingBackupTemporary.exists() && (!existingBackupTemporary.readable() || currentBytes == null
				|| !Arrays.equals(existingBackupTemporary.contents(), currentBytes))) {
			return new Uncommitted("A different backup temporary file exists and was preserved");
		}

		try {
			if (!existingStateTemporary.exists()) {
				files.writeAndForce(temporaryPath, candidateBytes);
			}
			if (current != null) {
				if (!existingBackupTemporary.exists()) {
					files.writeAndForce(backupTemporaryPath, currentBytes);
				}
				files.atomicReplace(backupTemporaryPath, backupPath);
				files.forceDirectory(directory);
			}
		} catch (IOException failure) {
			return new Uncommitted("State preparation failed before replacing the current state: " + failure.getMessage());
		}

		try {
			files.atomicReplace(temporaryPath, statePath);
		} catch (IOException failure) {
			return resolveFailedStateReplacement(candidate, current, failure);
		}

		try {
			files.forceDirectory(directory);
		} catch (IOException failure) {
			return new Uncertain(
					"State replacement is visible but parent directory durability could not be confirmed: "
							+ failure.getMessage(),
					observeCurrentState()
			);
		}
		return new Confirmed(candidate);
	}

	private CommitResult resolveFailedStateReplacement(GameState candidate, GameState previous, IOException failure) {
		try {
			if (!files.exists(statePath)) {
				return previous == null
						? new Uncommitted("Atomic state replacement failed before a state file was installed: " + failure.getMessage())
						: new Uncertain("Atomic replacement failed and the current state disappeared", Optional.empty());
			}
			GameState observed = codec.decode(new String(files.readAllBytes(statePath), StandardCharsets.UTF_8));
			if (observed.equals(candidate)) {
				try {
					files.forceDirectory(directory);
					return new Confirmed(candidate);
				} catch (IOException durabilityFailure) {
					return new Uncertain(
							"Candidate is visible after a failed atomic replacement, but directory durability is uncertain: "
									+ durabilityFailure.getMessage(),
							Optional.of(observed)
					);
				}
			}
			if (previous != null && observed.equals(previous)) {
				return new Uncommitted("Atomic state replacement failed; previous state remains current: " + failure.getMessage());
			}
			return new Uncertain("Atomic state replacement failed and a different valid state is present", Optional.of(observed));
		} catch (IOException | StateCodecException inspectionFailure) {
			return new Uncertain(
					"Atomic state replacement failed and the resulting disk state cannot be verified: "
							+ inspectionFailure.getMessage(),
					Optional.empty()
			);
		}
	}

	private Optional<GameState> observeCurrentState() {
		try {
			if (!files.exists(statePath)) {
				return Optional.empty();
			}
			return Optional.of(codec.decode(new String(files.readAllBytes(statePath), StandardCharsets.UTF_8)));
		} catch (IOException | StateCodecException failure) {
			return Optional.empty();
		}
	}

	private TemporaryRead readExistingTemporary(Path path) {
		try {
			if (!files.exists(path)) {
				return new TemporaryRead(false, true, null);
			}
			return new TemporaryRead(true, true, files.readAllBytes(path));
		} catch (IOException failure) {
			return new TemporaryRead(true, false, null);
		}
	}

	private BackupInspection inspectBackup() {
		try {
			if (!files.exists(backupPath)) {
				return new BackupInspection(Optional.empty(), Optional.empty());
			}
			GameState backup = codec.decode(new String(files.readAllBytes(backupPath), StandardCharsets.UTF_8));
			return new BackupInspection(Optional.of(backup), Optional.empty());
		} catch (IOException failure) {
			return new BackupInspection(
					Optional.empty(), Optional.of("unreadable: " + backupPath + ": " + failure.getMessage())
			);
		} catch (StateCodecException failure) {
			return new BackupInspection(
					Optional.empty(), Optional.of("invalid: " + backupPath + " at " + failure.field() + ": " + failure.getMessage())
			);
		}
	}

	private boolean hasTemporaryFiles() {
		try {
			return files.exists(temporaryPath) || files.exists(backupTemporaryPath);
		} catch (IOException failure) {
			return true;
		}
	}

	private record TemporaryRead(boolean exists, boolean readable, byte[] contents) {
	}

	private record BackupInspection(Optional<GameState> state, Optional<String> warning) {
		String warningSuffix() {
			return warning.map(value -> "; backup " + value).orElse("");
		}
	}
}
