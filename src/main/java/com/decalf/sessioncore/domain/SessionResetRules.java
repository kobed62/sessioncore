package com.decalf.sessioncore.domain;

import java.util.Objects;
import java.util.Map;

/** Resets SessionCore round and roster state without mutating Minecraft world data. */
public final class SessionResetRules {
	public Transition reset(GameState state, SessionSettings nextSettings) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(nextSettings, "nextSettings");
		long revision;
		try { revision = Math.incrementExact(state.revision()); }
		catch (ArithmeticException overflow) { return Transition.rejected(state, "Revision cannot be incremented"); }
		GameState reset = new GameState(revision, SessionPhase.IDLE, 0, nextSettings, Map.of(), Map.of(), Map.of(), Map.of(), null);
		return Transition.accepted(reset, "SessionCore reset to Session 0 with no pairs; Minecraft world and player inventories were not changed");
	}
}
