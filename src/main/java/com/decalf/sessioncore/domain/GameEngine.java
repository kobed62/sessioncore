package com.decalf.sessioncore.domain;

import java.util.Objects;

public final class GameEngine {
	private final SessionRules sessionRules;
	private final DuoRules duoRules;

	public GameEngine() {
		this(new SessionRules(), new DuoRules());
	}

	GameEngine(SessionRules sessionRules, DuoRules duoRules) {
		this.sessionRules = Objects.requireNonNull(sessionRules, "sessionRules");
		this.duoRules = Objects.requireNonNull(duoRules, "duoRules");
	}

	public Transition apply(GameState state, GameAction action, DecisionContext context) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		Objects.requireNonNull(context, "context");

		return switch (action) {
			case GameAction.PairPlayers pair -> duoRules.pair(state, pair, context);
			case GameAction.StartSession ignored -> sessionRules.start(state, context.nextSessionSettings());
			case GameAction.PauseSession ignored -> sessionRules.pause(state);
			case GameAction.ResumeSession ignored -> sessionRules.resume(state);
			case GameAction.EndSession ignored -> sessionRules.end(state);
		};
	}
}
