package com.decalf.sessioncore.domain.task;

import java.util.Objects;
import java.util.UUID;

/** Durable per-duo assignment with a frozen definition and bounded progress. */
public record TaskAssignment(UUID id, UUID duoId, int sessionNumber, TaskDefinition definition,
		TaskStatus status, long progress) {
	public static final long MAX_PROGRESS = 100_000;

	public TaskAssignment {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(duoId, "duoId");
		if (sessionNumber <= 0) throw new IllegalArgumentException("Assignment session number must be positive");
		Objects.requireNonNull(definition, "definition");
		Objects.requireNonNull(status, "status");
		if (progress < 0 || progress > MAX_PROGRESS) throw new IllegalArgumentException("Assignment progress is out of range");
	}
}
