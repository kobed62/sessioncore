package com.decalf.sessioncore.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

class DuoTest {
	@Test
	void rejectsPairingAPlayerWithThemself() {
		assertThrows(IllegalArgumentException.class, () -> DomainTestFixtures.duo(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_A,
				100
		));
	}

	@Test
	void rejectsNegativeBalance() {
		assertThrows(IllegalArgumentException.class, () -> DomainTestFixtures.duo(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B,
				-1
		));
	}
}
