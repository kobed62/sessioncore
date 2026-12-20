package com.decalf.sessioncore.domain;

import java.util.Objects;

public final class LifeTierRules {
	private LifeTierRules() { }

	public static LifeTier derive(long remainingTicks, SessionSettings settings) {
		Objects.requireNonNull(settings, "settings");
		if (remainingTicks < 0 || remainingTicks > settings.maximumBalanceTicks()) {
			throw new IllegalArgumentException("Remaining ticks are outside configured bounds");
		}
		if (remainingTicks == 0) return LifeTier.ELIMINATED;
		if (remainingTicks <= settings.yellowThresholdTicks()) return LifeTier.RED;
		if (remainingTicks <= settings.greenThresholdTicks()) return LifeTier.YELLOW;
		return LifeTier.GREEN;
	}
}
