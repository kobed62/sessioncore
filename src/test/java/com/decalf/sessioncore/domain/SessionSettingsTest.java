package com.decalf.sessioncore.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SessionSettingsTest {
	@Test
	void defaultsUseTheSpecifiedSecondsConvertedToTicks() {
		assertEquals(1_728_000, DomainTestFixtures.SETTINGS.initialBalanceTicks());
		assertEquals(12_096_000, DomainTestFixtures.SETTINGS.maximumBalanceTicks());
		assertEquals(1_152_000, DomainTestFixtures.SETTINGS.greenThresholdTicks());
		assertEquals(576_000, DomainTestFixtures.SETTINGS.yellowThresholdTicks());
		assertEquals(72_000, DomainTestFixtures.SETTINGS.deathPenaltyTicks());
		assertEquals(EliminationPolicy.STATUS_ONLY, DomainTestFixtures.SETTINGS.eliminationPolicy());
		assertEquals(RoleKind.BOOGEYMAN, DomainTestFixtures.SETTINGS.roleKind());
	}

	@Test
	void rejectsNegativeSeconds() {
		assertThrows(IllegalArgumentException.class, () -> SessionSettings.secondsToTicks(-1));
	}

	@Test
	void rejectsSecondsThatOverflowTickConversion() {
		assertThrows(ArithmeticException.class, () -> SessionSettings.secondsToTicks(Long.MAX_VALUE));
	}

	@Test
	void rejectsInvalidThresholdOrder() {
		assertThrows(IllegalArgumentException.class, () -> new SessionSettings(
				100, 1_000, 50, 50, 100, false, EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN
		));
	}

	@Test
	void rejectsMaximumBelowInitialBalance() {
		assertThrows(IllegalArgumentException.class, () -> new SessionSettings(
				1_001, 1_000, 800, 400, 100, false, EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN
		));
	}
}
