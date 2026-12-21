package com.decalf.sessioncore.domain;

import com.decalf.sessioncore.domain.task.TaskCatalog;

import java.util.Objects;
import java.util.Optional;

/** Explicit inputs that affect a decision but are not part of the current state or action. */
public record DecisionContext(SessionSettings nextSessionSettings, Optional<TaskCatalog> taskCatalog) {
	public DecisionContext(SessionSettings nextSessionSettings) {
		this(nextSessionSettings, Optional.empty());
	}

	public DecisionContext(SessionSettings nextSessionSettings, TaskCatalog taskCatalog) {
		this(nextSessionSettings, Optional.of(Objects.requireNonNull(taskCatalog, "taskCatalog")));
	}

	public DecisionContext {
		Objects.requireNonNull(nextSessionSettings, "nextSessionSettings");
		Objects.requireNonNull(taskCatalog, "taskCatalog");
	}

	public static DecisionContext usingCurrentSettings(GameState state) {
		return new DecisionContext(Objects.requireNonNull(state, "state").settings());
	}
}
