package com.decalf.sessioncore.application;

import java.util.Objects;

/** Monotonic, server-tick-driven coordinator for dirty state checkpoints. */
public final class CheckpointCoordinator {
	private final GameService service;
	private final long intervalNanos;
	private long lastCheckpointNanos;

	public CheckpointCoordinator(GameService service, int intervalSeconds, long startedAtNanos) {
		this.service = Objects.requireNonNull(service, "service");
		if (intervalSeconds < 1) throw new IllegalArgumentException("Checkpoint interval must be positive");
		this.intervalNanos = Math.multiplyExact((long) intervalSeconds, 1_000_000_000L);
		this.lastCheckpointNanos = startedAtNanos;
	}

	public GameService.CheckpointResult onTick(long nowNanos) {
		if (nowNanos - lastCheckpointNanos < intervalNanos) {
			return new GameService.CheckpointResult(false, service.isFaulted(), "Checkpoint interval has not elapsed");
		}
		lastCheckpointNanos = nowNanos;
		return service.checkpoint();
	}

	public GameService.CheckpointResult shutdown() {
		return service.shutdownSave();
	}
}
