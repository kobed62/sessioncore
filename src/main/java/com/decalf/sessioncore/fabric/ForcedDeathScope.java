package com.decalf.sessioncore.fabric;

import java.util.Objects;
import java.util.UUID;

/** Synchronous, target-specific recursion guard for the post-death callback. */
final class ForcedDeathScope {
	private UUID targetId;
	private boolean callbackObserved;

	boolean run(UUID target, Runnable kill) {
		Objects.requireNonNull(target, "target");
		Objects.requireNonNull(kill, "kill");
		if (targetId != null) throw new IllegalStateException("A forced-death scope is already active");
		targetId = target;
		callbackObserved = false;
		try {
			kill.run();
			return callbackObserved;
		} finally {
			targetId = null;
			callbackObserved = false;
		}
	}

	boolean suppress(UUID victimId) {
		if (targetId == null || !targetId.equals(victimId)) return false;
		callbackObserved = true;
		return true;
	}

	boolean isActive() { return targetId != null; }
}
