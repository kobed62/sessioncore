package com.decalf.sessioncore.domain;

import java.util.Objects;
import java.util.List;

public record Transition(Outcome outcome, GameState state, boolean requiresCommit, String message,
		List<PlannedEffect> effects) {
	public Transition(Outcome outcome, GameState state, boolean requiresCommit, String message) {
		this(outcome, state, requiresCommit, message, List.of());
	}

	public Transition {
		Objects.requireNonNull(outcome, "outcome");
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(message, "message");
		effects = List.copyOf(Objects.requireNonNull(effects, "effects"));
		if (outcome != Outcome.ACCEPTED && requiresCommit) {
			throw new IllegalArgumentException("Only accepted transitions can require a commit");
		}
		if (outcome != Outcome.ACCEPTED && !effects.isEmpty()) {
			throw new IllegalArgumentException("Only accepted transitions can contain effects");
		}
		if (!effects.isEmpty() && !requiresCommit) {
			throw new IllegalArgumentException("Transitions with effects must require a critical commit");
		}
	}

	public static Transition accepted(GameState state, String message) {
		return new Transition(Outcome.ACCEPTED, state, true, message);
	}

	public static Transition accepted(GameState state, String message, List<PlannedEffect> effects) {
		return new Transition(Outcome.ACCEPTED, state, true, message, effects);
	}

	public static Transition dirty(GameState state, String message) {
		return new Transition(Outcome.ACCEPTED, state, false, message);
	}

	public static Transition rejected(GameState unchangedState, String message) {
		return new Transition(Outcome.REJECTED, unchangedState, false, message);
	}

	public static Transition noChange(GameState unchangedState, String message) {
		return new Transition(Outcome.NO_CHANGE, unchangedState, false, message);
	}

	public enum Outcome {
		ACCEPTED,
		REJECTED,
		NO_CHANGE
	}
}
