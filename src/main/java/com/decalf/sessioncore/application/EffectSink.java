package com.decalf.sessioncore.application;

import com.decalf.sessioncore.domain.GameAction;
import com.decalf.sessioncore.domain.GameState;

@FunctionalInterface
public interface EffectSink {
	void apply(GameAction action, GameState before, GameState committed);

	static EffectSink noop() {
		return (action, before, committed) -> { };
	}
}
