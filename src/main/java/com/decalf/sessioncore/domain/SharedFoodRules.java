package com.decalf.sessioncore.domain;

/** Bounds and conservative startup reconciliation for linked food values. */
public final class SharedFoodRules {
	public static final int MAX_FOOD_LEVEL = 20;
	public static final float MAX_EXHAUSTION = 40.0f;

	private SharedFoodRules() { }

	public static Snapshot reconcile(Snapshot first, Snapshot second) {
		int food = Math.min(first.foodLevel(), second.foodLevel());
		float saturation = Math.min(Math.min(first.saturation(), second.saturation()), food);
		float exhaustion = Math.max(first.exhaustion(), second.exhaustion());
		return new Snapshot(food, saturation, exhaustion);
	}

	public static Snapshot snapshot(int foodLevel, float saturation, float exhaustion) {
		if (!Float.isFinite(saturation) || !Float.isFinite(exhaustion)) {
			throw new IllegalArgumentException("Saturation and exhaustion must be finite");
		}
		int food = Math.clamp(foodLevel, 0, MAX_FOOD_LEVEL);
		float boundedSaturation = Math.clamp(saturation, 0.0f, food);
		float boundedExhaustion = Math.clamp(exhaustion, 0.0f, MAX_EXHAUSTION);
		return new Snapshot(food, boundedSaturation, boundedExhaustion);
	}

	public record Snapshot(int foodLevel, float saturation, float exhaustion) {
		public Snapshot {
			if (foodLevel < 0 || foodLevel > MAX_FOOD_LEVEL) throw new IllegalArgumentException("Invalid food level");
			if (!Float.isFinite(saturation) || saturation < 0.0f || saturation > foodLevel) {
				throw new IllegalArgumentException("Invalid saturation");
			}
			if (!Float.isFinite(exhaustion) || exhaustion < 0.0f || exhaustion > MAX_EXHAUSTION) {
				throw new IllegalArgumentException("Invalid exhaustion");
			}
		}
	}
}
