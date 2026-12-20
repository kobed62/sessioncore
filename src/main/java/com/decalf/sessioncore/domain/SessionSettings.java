package com.decalf.sessioncore.domain;

import java.util.Objects;

/** Gameplay settings stored in server ticks. Configuration input is expressed in seconds. */
public record SessionSettings(
		long initialBalanceTicks,
		long maximumBalanceTicks,
		long greenThresholdTicks,
		long yellowThresholdTicks,
		long deathPenaltyTicks,
		boolean tickOfflineDuos,
		EliminationPolicy eliminationPolicy,
		RoleKind roleKind
) {
	public static final long TICKS_PER_SECOND = 20;

	public SessionSettings {
		if (!isWholeSecond(initialBalanceTicks)
				|| !isWholeSecond(maximumBalanceTicks)
				|| !isWholeSecond(greenThresholdTicks)
				|| !isWholeSecond(yellowThresholdTicks)
				|| !isWholeSecond(deathPenaltyTicks)) {
			throw new IllegalArgumentException("Configured durations must be whole seconds represented in ticks");
		}
		if (initialBalanceTicks <= 0) {
			throw new IllegalArgumentException("Initial balance must be positive");
		}
		if (maximumBalanceTicks < initialBalanceTicks) {
			throw new IllegalArgumentException("Maximum balance must be at least the initial balance");
		}
		if (yellowThresholdTicks <= 0 || yellowThresholdTicks >= greenThresholdTicks) {
			throw new IllegalArgumentException("Thresholds must satisfy 0 < yellow < green");
		}
		if (greenThresholdTicks > maximumBalanceTicks) {
			throw new IllegalArgumentException("Green threshold cannot exceed the maximum balance");
		}
		if (deathPenaltyTicks <= 0 || deathPenaltyTicks > maximumBalanceTicks) {
			throw new IllegalArgumentException("Death penalty must be positive and no greater than the maximum balance");
		}
		Objects.requireNonNull(eliminationPolicy, "eliminationPolicy");
		Objects.requireNonNull(roleKind, "roleKind");
	}

	public static SessionSettings defaults() {
		return fromSeconds(
				86_400, 604_800, 57_600, 28_800, 3_600, false,
				EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN
		);
	}

	public static SessionSettings fromSeconds(
			long initialBalanceSeconds,
			long maximumBalanceSeconds,
			long greenThresholdSeconds,
			long yellowThresholdSeconds,
			long deathPenaltySeconds,
			boolean tickOfflineDuos,
			EliminationPolicy eliminationPolicy,
			RoleKind roleKind
	) {
		return new SessionSettings(
				secondsToTicks(initialBalanceSeconds),
				secondsToTicks(maximumBalanceSeconds),
				secondsToTicks(greenThresholdSeconds),
				secondsToTicks(yellowThresholdSeconds),
				secondsToTicks(deathPenaltySeconds),
				tickOfflineDuos,
				eliminationPolicy,
				roleKind
		);
	}

	public static long secondsToTicks(long seconds) {
		if (seconds < 0) {
			throw new IllegalArgumentException("Seconds cannot be negative");
		}
		return Math.multiplyExact(seconds, TICKS_PER_SECOND);
	}

	private static boolean isWholeSecond(long ticks) {
		return ticks % TICKS_PER_SECOND == 0;
	}
}
