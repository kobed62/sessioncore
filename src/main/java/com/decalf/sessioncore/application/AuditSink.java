package com.decalf.sessioncore.application;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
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
			String action,
			UUID actorId,
			long revision,
			String outcome,
			Map<String, Object> details
	) {
		public AuditEntry {
			Objects.requireNonNull(timestamp, "timestamp");
			Objects.requireNonNull(actionId, "actionId");
			Objects.requireNonNull(action, "action");
			Objects.requireNonNull(outcome, "outcome");
			details = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(
					Objects.requireNonNull(details, "details")));
			for (Map.Entry<String, Object> entry : details.entrySet()) {
				Object value = entry.getValue();
				if (!(value instanceof String || value instanceof Number || value instanceof Boolean))
					throw new IllegalArgumentException("Audit details must contain only scalar values");
			}
		}
	}
}
