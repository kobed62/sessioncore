package com.decalf.sessioncore.application;

import com.decalf.sessioncore.domain.GameAction;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.PlannedEffect;

import java.util.List;

@FunctionalInterface
public interface EffectSink {
	void apply(GameAction action, GameState before, GameState committed);

	default void apply(GameAction action, GameState before, GameState committed, List<PlannedEffect> plannedEffects) {
		apply(action, before, committed);
	}

	static EffectSink noop() {
		return (action, before, committed) -> { };
	}
}
