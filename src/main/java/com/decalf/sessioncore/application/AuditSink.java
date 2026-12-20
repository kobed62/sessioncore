package com.decalf.sessioncore.application;

import com.decalf.sessioncore.domain.GameAction;
import com.decalf.sessioncore.domain.GameState;

import java.time.Instant;
import java.util.UUID;

@FunctionalInterface
public interface AuditSink {
	void append(AuditEntry entry) throws Exception;

	static AuditSink noop() {
		return entry -> { };
	}

	record AuditEntry(
			Instant timestamp,
			UUID actionId,
			String actionType,
			UUID actorId,
			long revision,
			GameState before,
			GameState after,
			String outcome
	) { }
}
