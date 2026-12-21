package com.decalf.sessioncore.domain.task;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Immutable task definitions loaded as one validated catalog. */
public record TaskCatalog(List<TaskDefinition> definitions) {
	public static final int MAX_DEFINITIONS = 256;

	public TaskCatalog {
		Objects.requireNonNull(definitions, "definitions");
		definitions = List.copyOf(definitions);
		if (definitions.isEmpty() || definitions.size() > MAX_DEFINITIONS) {
			throw new IllegalArgumentException("Task catalog must contain between 1 and " + MAX_DEFINITIONS + " definitions");
		}
		HashSet<String> ids = new HashSet<>();
		for (TaskDefinition definition : definitions) {
			Objects.requireNonNull(definition, "task definition");
			if (!ids.add(definition.id())) throw new IllegalArgumentException("Task IDs must be unique");
		}
	}
}
