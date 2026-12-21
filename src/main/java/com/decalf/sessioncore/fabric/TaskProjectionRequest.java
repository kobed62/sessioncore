package com.decalf.sessioncore.fabric;

import java.util.Objects;
import java.util.UUID;

/** Runtime-only request to project the latest accepted task privately to one player. */
record TaskProjectionRequest(UUID playerId, UUID assignmentId, UUID duoId, int sessionNumber,
		long committedRevision, Origin origin) {
	enum Origin {
		LIVE_ASSIGNMENT,
		POST_ANIMATION_BOOK,
		RECONCILIATION
	}

	TaskProjectionRequest {
		Objects.requireNonNull(playerId, "playerId");
		Objects.requireNonNull(origin, "origin");
		if (origin == Origin.LIVE_ASSIGNMENT || origin == Origin.POST_ANIMATION_BOOK) {
			Objects.requireNonNull(assignmentId, "assignmentId");
			Objects.requireNonNull(duoId, "duoId");
			if (sessionNumber <= 0) throw new IllegalArgumentException("Session number must be positive");
			if (committedRevision < 0) throw new IllegalArgumentException("Committed revision cannot be negative");
		} else if (assignmentId != null || duoId != null || sessionNumber != 0 || committedRevision != 0) {
			throw new IllegalArgumentException("Reconciliation requests must be UUID-only");
		}
	}

	static TaskProjectionRequest liveAssignment(UUID playerId, UUID assignmentId, UUID duoId,
			int sessionNumber, long committedRevision) {
		return new TaskProjectionRequest(playerId, assignmentId, duoId, sessionNumber, committedRevision,
				Origin.LIVE_ASSIGNMENT);
	}

	static TaskProjectionRequest postAnimationBook(UUID playerId, UUID assignmentId, UUID duoId,
			int sessionNumber, long committedRevision) {
		return new TaskProjectionRequest(playerId, assignmentId, duoId, sessionNumber, committedRevision,
				Origin.POST_ANIMATION_BOOK);
	}

	static TaskProjectionRequest reconcile(UUID playerId) {
		return new TaskProjectionRequest(playerId, null, null, 0, 0, Origin.RECONCILIATION);
	}

	boolean isLiveAssignment() {
		return origin == Origin.LIVE_ASSIGNMENT;
	}

	boolean isPostAnimationBook() {
		return origin == Origin.POST_ANIMATION_BOOK;
	}
}
