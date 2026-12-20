package com.decalf.sessioncore.domain;

import java.util.Objects;
import java.util.UUID;

public record Duo(UUID id, UUID playerA, UUID playerB, long remainingTicks) {
	public Duo {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(playerA, "playerA");
		Objects.requireNonNull(playerB, "playerB");

		if (playerA.equals(playerB)) {
			throw new IllegalArgumentException("A player cannot be paired with themselves");
		}
		if (remainingTicks < 0) {
			throw new IllegalArgumentException("Remaining time cannot be negative");
		}
	}
}
