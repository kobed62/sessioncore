package com.decalf.sessioncore.configuration;

public record StorageSettings(int checkpointSeconds) {
	public static final int MIN_CHECKPOINT_SECONDS = 1;
	public static final int MAX_CHECKPOINT_SECONDS = 3_600;

	public StorageSettings {
		if (checkpointSeconds < MIN_CHECKPOINT_SECONDS || checkpointSeconds > MAX_CHECKPOINT_SECONDS) {
			throw new IllegalArgumentException("Checkpoint interval must be between 1 and 3600 seconds");
		}
	}
}
