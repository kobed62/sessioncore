package com.decalf.sessioncore.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PartnerDeathRulesTest {
	private static final UUID TARGET = UUID.randomUUID();
	private static final UUID EVENT = UUID.randomUUID();
	private static final PendingPartnerDeath MARKER = new PendingPartnerDeath(EVENT, UUID.randomUUID(),
			UUID.randomUUID(), TARGET);

	@Test
	void clearsOnlyTheMarkerForTheAcceptedEvent() {
		GameState state = new GameState(4, SessionPhase.PAUSED, 1, SessionSettings.defaults(), Map.of(), Map.of(),
				Map.of(TARGET, MARKER));
		PartnerDeathRules rules = new PartnerDeathRules();
		Transition stale = rules.reconcile(state, new GameAction.ReconcilePartnerDeath(TARGET, UUID.randomUUID()));
		assertSame(state, stale.state());
		assertEquals(Transition.Outcome.NO_CHANGE, stale.outcome());

		Transition cleared = rules.reconcile(state, new GameAction.ReconcilePartnerDeath(TARGET, EVENT));
		assertEquals(Transition.Outcome.ACCEPTED, cleared.outcome());
		assertTrue(cleared.state().pendingPartnerDeaths().isEmpty());
		assertEquals(5, cleared.state().revision());
	}

	@Test
	void domainSnapshotsKeepMarkersForOrdinaryStateChanges() {
		Duo duo = new Duo(MARKER.duoId(), MARKER.victimId(), TARGET, 100);
		GameState state = GameState.create(0, SessionPhase.PAUSED, 1, SessionSettings.defaults(), List.of(duo), Map.of(),
				Map.of(TARGET, MARKER));
		GameState changed = new GameState(1, state.phase(), state.sessionNumber(), state.settings(), state.duos(),
				state.noticesByPlayer(), state.pendingPartnerDeaths());
		assertEquals(state.pendingPartnerDeaths(), changed.pendingPartnerDeaths());
	}
}
