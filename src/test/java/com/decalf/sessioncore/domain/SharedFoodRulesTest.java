package com.decalf.sessioncore.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SharedFoodRulesTest {
	@Test
	void reconciliationUsesLowerFoodAndSaturationAndHigherExhaustion() {
		assertEquals(new SharedFoodRules.Snapshot(12, 4.0f, 3.0f),
				SharedFoodRules.reconcile(new SharedFoodRules.Snapshot(16, 8.0f, 2.0f),
						new SharedFoodRules.Snapshot(12, 4.0f, 3.0f)));
	}

	@Test
	void snapshotClampsValuesToVanillaFoodBounds() {
		assertEquals(new SharedFoodRules.Snapshot(20, 20.0f, 40.0f),
				SharedFoodRules.snapshot(24, 25.0f, 45.0f));
		assertEquals(new SharedFoodRules.Snapshot(0, 0.0f, 0.0f),
				SharedFoodRules.snapshot(-4, -1.0f, -2.0f));
	}

	@Test
	void rejectsNonFiniteFoodValues() {
		assertThrows(IllegalArgumentException.class,
				() -> SharedFoodRules.snapshot(10, Float.NaN, 0.0f));
		assertThrows(IllegalArgumentException.class,
				() -> new SharedFoodRules.Snapshot(10, 11.0f, 0.0f));
	}
}
