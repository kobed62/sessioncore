package com.decalf.sessioncore.domain;

import java.util.Objects;
import java.util.UUID;

public sealed interface GameAction
		permits GameAction.PairPlayers, GameAction.StartSession, GameAction.PauseSession,
		GameAction.ResumeSession, GameAction.EndSession {

	record PairPlayers(UUID duoId, UUID playerA, UUID playerB) implements GameAction {
		public PairPlayers {
			Objects.requireNonNull(duoId, "duoId");
			Objects.requireNonNull(playerA, "playerA");
			Objects.requireNonNull(playerB, "playerB");
		}
	}

	record StartSession() implements GameAction {
	}

	record PauseSession() implements GameAction {
	}

	record ResumeSession() implements GameAction {
	}

	record EndSession() implements GameAction {
	}
}
