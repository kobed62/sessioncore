package com.decalf.sessioncore.fabric;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class OnlinePlayerPresenceTest {
	@Test
	void initializesUpdatesAndReconcilesUuidOnlyPresence() {
		UUID alice = UUID.randomUUID();
		UUID bob = UUID.randomUUID();
		UUID stale = UUID.randomUUID();
		OnlinePlayerPresence presence = new OnlinePlayerPresence();
		presence.initialize(Set.of(alice, bob));
		assertEquals(Set.of(alice, bob), presence.snapshot());

		presence.playerDisconnected(bob);
		assertEquals(Set.of(alice), presence.snapshot());
		presence.playerJoined(stale);
		assertEquals(Set.of(alice, stale), presence.snapshot());

		presence.reconcile(Set.of(bob));
		assertEquals(Set.of(bob), presence.snapshot());
		assertThrows(UnsupportedOperationException.class, () -> presence.snapshot().clear());
	}
}
