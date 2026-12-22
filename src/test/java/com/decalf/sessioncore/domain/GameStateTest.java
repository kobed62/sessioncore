package com.decalf.sessioncore.domain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameStateTest {
	@Test
	void createsAnEmptyIdleState() {
		GameState state = GameState.empty(DomainTestFixtures.SETTINGS);

		assertEquals(0, state.revision());
		assertEquals(SessionPhase.IDLE, state.phase());
		assertEquals(0, state.sessionNumber());
		assertEquals(Map.of(), state.duos());
	}

	@Test
	void rejectsDuplicateDuoIds() {
		Duo first = DomainTestFixtures.duo(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B,
				100
		);
		Duo second = DomainTestFixtures.duo(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_C,
				DomainTestFixtures.PLAYER_D,
				100
		);

		assertThrows(IllegalArgumentException.class, () -> GameState.create(
				0, SessionPhase.IDLE, 0, DomainTestFixtures.SETTINGS, List.of(first, second)
		));
	}

	@Test
	void rejectsPlayerMembershipInMultipleDuos() {
		Duo first = DomainTestFixtures.duo(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B,
				100
		);
		Duo second = DomainTestFixtures.duo(
				DomainTestFixtures.DUO_TWO,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_C,
				100
		);

		assertThrows(IllegalArgumentException.class, () -> GameState.create(
				0, SessionPhase.IDLE, 0, DomainTestFixtures.SETTINGS, List.of(first, second)
		));
	}

	@Test
	void rejectsBalanceAboveConfiguredMaximum() {
		Duo overLimit = DomainTestFixtures.duo(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B,
				DomainTestFixtures.SETTINGS.maximumBalanceTicks() + 1
		);

		assertThrows(IllegalArgumentException.class, () -> GameState.create(
				0, SessionPhase.IDLE, 0, DomainTestFixtures.SETTINGS, List.of(overLimit)
		));
	}

	@Test
	void defensivelyCopiesDuoCollectionAndExposesAnImmutableMap() {
		List<Duo> source = new ArrayList<>();
		source.add(DomainTestFixtures.duo(
				DomainTestFixtures.DUO_ONE,
				DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B,
				100
		));
		GameState state = GameState.create(0, SessionPhase.IDLE, 0, DomainTestFixtures.SETTINGS, source);
		source.clear();

		assertEquals(1, state.duos().size());
		assertThrows(UnsupportedOperationException.class, () -> state.duos().clear());
		assertThrows(UnsupportedOperationException.class, () -> state.playerToDuo().clear());
	}

	@Test
	void derivesReversePlayerLookupFromDuoMapWithoutPersistedInput() {
		Duo first = DomainTestFixtures.duo(DomainTestFixtures.DUO_ONE, DomainTestFixtures.PLAYER_A,
				DomainTestFixtures.PLAYER_B, 100);
		Duo second = DomainTestFixtures.duo(DomainTestFixtures.DUO_TWO, DomainTestFixtures.PLAYER_C,
				DomainTestFixtures.PLAYER_D, 100);
		GameState state = GameState.create(0, SessionPhase.IDLE, 0, DomainTestFixtures.SETTINGS, List.of(first, second));

		assertEquals(first, state.findDuoByPlayer(DomainTestFixtures.PLAYER_A).orElseThrow());
		assertEquals(DomainTestFixtures.PLAYER_B, state.findPartnerId(DomainTestFixtures.PLAYER_A).orElseThrow());
		assertEquals(DomainTestFixtures.DUO_TWO, state.playerToDuo().get(DomainTestFixtures.PLAYER_D));
		assertTrue(state.findDuoByPlayer(java.util.UUID.randomUUID()).isEmpty());
	}

	@Test
	void rejectsSessionNumbersThatConflictWithThePhase() {
		assertThrows(IllegalArgumentException.class, () -> new GameState(
				0, SessionPhase.ACTIVE, 0, DomainTestFixtures.SETTINGS, Map.of()
		));
	}

	@Test
	void rejectsNegativeRevision() {
		assertThrows(IllegalArgumentException.class, () -> new GameState(
				-1, SessionPhase.IDLE, 0, DomainTestFixtures.SETTINGS, Map.of()
		));
	}
}
