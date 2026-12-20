package com.decalf.sessioncore.domain;

import java.util.Objects;

/** Explicit inputs that affect a decision but are not part of the current state or action. */
public record DecisionContext(SessionSettings nextSessionSettings) {
	public DecisionContext {
		Objects.requireNonNull(nextSessionSettings, "nextSessionSettings");
	}

	public static DecisionContext usingCurrentSettings(GameState state) {
		return new DecisionContext(Objects.requireNonNull(state, "state").settings());
	}
}
