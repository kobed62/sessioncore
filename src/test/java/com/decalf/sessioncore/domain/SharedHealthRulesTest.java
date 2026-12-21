package com.decalf.sessioncore.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SharedHealthRulesTest {
	@Test
	void reconciliationUsesLowestCurrentHealthAndSharedMaximum() {
		assertEquals(11.0f, SharedHealthRules.reconcile(17.0f, 20.0f, 11.0f, 16.0f));
		assertEquals(16.0f, SharedHealthRules.reconcile(19.0f, 20.0f, 18.0f, 16.0f));
	}

	@Test
	void sourcePostMitigationHealthLossIsAppliedOnceToBothPlayers() {
		assertEquals(13.5f, SharedHealthRules.afterDamage(20.0f, 13.5f, 20.0f, 20.0f, 20.0f));
	}

	@Test
	void oneObservedHealingAmountRaisesTheSharedValueOnce() {
		assertEquals(13.5f, SharedHealthRules.afterHealing(12.0f, 13.5f, 12.0f, 20.0f, 20.0f));
	}

	@Test
	void healingIsCappedAndCannotRaiseAConservativelyLowerPartnerByMoreThanTheObservedGain() {
		assertEquals(20.0f, SharedHealthRules.afterHealing(19.0f, 22.0f, 19.0f, 20.0f, 24.0f));
		assertEquals(13.0f, SharedHealthRules.afterHealing(15.0f, 17.0f, 11.0f, 20.0f, 20.0f));
	}

	@Test
	void sourceMaximumDifferenceBoundsSharedHealthWithoutGrantingHealth() {
		assertEquals(9.0f, SharedHealthRules.afterDamage(20.0f, 9.0f, 20.0f, 20.0f, 10.0f));
		assertEquals(7.0f, SharedHealthRules.afterDamage(10.0f, 7.0f, 10.0f, 20.0f, 10.0f));
	}

	@Test
	void divergentPartnerHealthIsReducedConservatively() {
		assertEquals(6.0f, SharedHealthRules.afterDamage(14.0f, 12.0f, 8.0f, 20.0f, 20.0f));
	}

	@Test
	void rejectsNonFiniteAndInvalidVitals() {
		assertThrows(IllegalArgumentException.class,
				() -> SharedHealthRules.reconcile(Float.NaN, 20.0f, 20.0f, 20.0f));
		assertThrows(IllegalArgumentException.class,
				() -> SharedHealthRules.reconcile(20.0f, 20.0f, -1.0f, 20.0f));
		assertThrows(IllegalArgumentException.class,
				() -> SharedHealthRules.reconcile(20.0f, 0.0f, 20.0f, 20.0f));
	}
}
