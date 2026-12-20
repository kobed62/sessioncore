package com.decalf.sessioncore.domain;

import java.util.Objects;

public record Transition(Outcome outcome, GameState state, boolean requiresCommit, String message) {
	public Transition {
		Objects.requireNonNull(outcome, "outcome");
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(message, "message");
		if (outcome != Outcome.ACCEPTED && requiresCommit) {
			throw new IllegalArgumentException("Only accepted transitions can require a commit");
		}
	}

	public static Transition accepted(GameState state, String message) {
		return new Transition(Outcome.ACCEPTED, state, true, message);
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
