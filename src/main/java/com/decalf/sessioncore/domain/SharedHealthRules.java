package com.decalf.sessioncore.domain;

/** Pure bounds and conservative reconciliation for a duo's shared health value. */
public final class SharedHealthRules {
	private SharedHealthRules() { }

	public static float reconcile(float healthA, float maximumA, float healthB, float maximumB) {
		validateHealth(healthA, "healthA");
		validateHealth(healthB, "healthB");
		validateMaximum(maximumA, "maximumA");
		validateMaximum(maximumB, "maximumB");
		return Math.min(Math.min(healthA, healthB), Math.min(maximumA, maximumB));
	}

	/** Returns one common value after the source's actual post-mitigation health loss. */
	public static float afterDamage(float healthBefore, float sourceHealthAfter, float partnerHealthBefore,
			float sourceMaximum, float partnerMaximum) {
		validateHealth(healthBefore, "healthBefore");
		validateHealth(sourceHealthAfter, "sourceHealthAfter");
		validateHealth(partnerHealthBefore, "partnerHealthBefore");
		validateMaximum(sourceMaximum, "sourceMaximum");
		validateMaximum(partnerMaximum, "partnerMaximum");

		float sharedMaximum = Math.min(sourceMaximum, partnerMaximum);
		float sourceAfter = Math.min(sourceHealthAfter, sharedMaximum);
		float partnerBefore = Math.min(partnerHealthBefore, sharedMaximum);
		float sharedBefore = Math.min(healthBefore, sharedMaximum);
		float actualHealthLoss = Math.max(0.0f, sharedBefore - sourceAfter);
		float partnerAfter = Math.max(0.0f, partnerBefore - actualHealthLoss);
		return Math.min(sourceAfter, partnerAfter);
	}

	/** Applies one observed healing amount to the current conservative shared value. */
	public static float afterHealing(float healthBefore, float sourceHealthAfter, float partnerHealthBefore,
			float sourceMaximum, float partnerMaximum) {
		validateHealth(healthBefore, "healthBefore");
		validateHealth(sourceHealthAfter, "sourceHealthAfter");
		validateHealth(partnerHealthBefore, "partnerHealthBefore");
		validateMaximum(sourceMaximum, "sourceMaximum");
		validateMaximum(partnerMaximum, "partnerMaximum");

		float sharedMaximum = Math.min(sourceMaximum, partnerMaximum);
		float sharedBefore = Math.min(Math.min(healthBefore, partnerHealthBefore), sharedMaximum);
		float healing = Math.max(0.0f, sourceHealthAfter - healthBefore);
		return Math.min(sharedMaximum, sharedBefore + healing);
	}

	private static void validateHealth(float health, String name) {
		if (!Float.isFinite(health) || health < 0.0f) {
			throw new IllegalArgumentException(name + " must be finite and nonnegative");
		}
	}

	private static void validateMaximum(float maximum, String name) {
		if (!Float.isFinite(maximum) || maximum <= 0.0f) {
			throw new IllegalArgumentException(name + " must be finite and positive");
		}
	}
}
