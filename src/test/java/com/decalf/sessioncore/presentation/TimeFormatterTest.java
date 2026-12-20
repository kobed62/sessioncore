package com.decalf.sessioncore.presentation;

import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.EliminationPolicy;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.LifeTier;
import com.decalf.sessioncore.domain.RoleKind;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.SessionSettings;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimeFormatterTest {
	private static final UUID DUO = UUID.randomUUID();
	private static final UUID ALICE = UUID.randomUUID();
	private static final UUID BOB = UUID.randomUUID();
	private static final SessionSettings SETTINGS = SessionSettings.fromSeconds(4, 10, 4, 2, 1, false,
			EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN);

	@Test
	void usesCeilingSecondsForFractionalTicks() {
		assertEquals("00:00:01", TimeFormatter.formatRemainingTicks(19));
		assertEquals("00:00:01", TimeFormatter.formatRemainingTicks(20));
		assertEquals("00:00:02", TimeFormatter.formatRemainingTicks(21));
	}

	@Test
	void hoursDoNotWrapAtTwentyFour() {
		assertEquals("24:00:00", TimeFormatter.formatRemainingTicks(24L * 3_600 * 20));
		assertEquals("168:00:00", TimeFormatter.formatRemainingTicks(7L * 24 * 3_600 * 20));
	}

	@Test
	void rejectsNegativeDisplayTime() {
		assertThrows(IllegalArgumentException.class, () -> TimeFormatter.formatRemainingTicks(-1));
	}

	@Test
	void publicProjectionContainsOnlyTierAndPrivateProjectionContainsOwnClockAndPhase() {
		GameState state = GameState.create(0, SessionPhase.PAUSED, 1, SETTINGS,
				List.of(new Duo(DUO, ALICE, BOB, 80)));
		PlayerViewProjection.PublicPlayerView publicView = PlayerViewProjection.publicView(state, ALICE).orElseThrow();
		assertEquals(LifeTier.YELLOW, publicView.tier());

		PlayerViewProjection.PrivatePlayerView privateView = PlayerViewProjection.privateView(state, ALICE, false);
		assertEquals(80, privateView.remainingTicks().orElseThrow());
		assertEquals(LifeTier.YELLOW, privateView.tier().orElseThrow());
		assertEquals(SessionPhase.PAUSED, privateView.phase());
		assertFalse(privateView.faulted());
		assertTrue(PlayerViewProjection.publicView(state, UUID.randomUUID()).isEmpty());
	}

	@Test
	void hudShowsPauseAndFaultAndDoesNotIncludePrivateDataForUnpairedPlayers() {
		GameState state = GameState.create(0, SessionPhase.PAUSED, 1, SETTINGS,
				List.of(new Duo(DUO, ALICE, BOB, 80)));
		assertEquals("Life YELLOW | 00:00:04 | PAUSED",
				PrivateHudText.format(PlayerViewProjection.privateView(state, ALICE, false)));
		assertEquals("Life YELLOW | 00:00:04 | FAULT",
				PrivateHudText.format(PlayerViewProjection.privateView(state, ALICE, true)));
		assertEquals("SessionCore | PAUSED",
				PrivateHudText.format(PlayerViewProjection.privateView(state, UUID.randomUUID(), false)));
	}
}
