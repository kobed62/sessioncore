package com.decalf.sessioncore.persistence;

import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.SessionSettings;
import com.decalf.sessioncore.domain.Notice;
import com.decalf.sessioncore.domain.PendingPartnerDeath;
import com.decalf.sessioncore.domain.GameAction;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StateCodecTest {
	private final StateCodec codec = new StateCodec();

	@Test
	void roundTripsEveryCurrentPhaseAndStoresSettingsInSecondsAndBalancesInTicks() {
		Duo duo = duo("00000000-0000-0000-0000-000000000001", "00000000-0000-0000-0000-000000000011",
				"00000000-0000-0000-0000-000000000012", 1_234_567);
		List<GameState> states = List.of(
				GameState.create(0, SessionPhase.IDLE, 0, SessionSettings.defaults(), List.of(duo)),
				GameState.create(4, SessionPhase.ACTIVE, 1, SessionSettings.defaults(), List.of(duo)),
				GameState.create(5, SessionPhase.PAUSED, 1, SessionSettings.defaults(), List.of(duo)),
				GameState.create(6, SessionPhase.ENDED, 1, SessionSettings.defaults(), List.of(duo))
		);

		for (GameState state : states) {
			String json = codec.encode(state);
			assertEquals(state, codec.decode(json));
			assertTrue(json.contains("\"maxSeconds\": 604800"));
			assertTrue(json.contains("\"remainingTicks\": 1234567"));
		}
	}

	@Test
	void rejectsDuplicateDuoIds() {
		GameState state = GameState.create(0, SessionPhase.IDLE, 0, SessionSettings.defaults(), List.of(
				duo("00000000-0000-0000-0000-000000000001", "00000000-0000-0000-0000-000000000011",
						"00000000-0000-0000-0000-000000000012", 100),
				duo("00000000-0000-0000-0000-000000000002", "00000000-0000-0000-0000-000000000013",
						"00000000-0000-0000-0000-000000000014", 100)
		));
		String json = codec.encode(state).replace(
				"00000000-0000-0000-0000-000000000002",
				"00000000-0000-0000-0000-000000000001"
		);

		StateCodecException failure = assertThrows(StateCodecException.class, () -> codec.decode(json));

		assertEquals("duos[1].id", failure.field());
	}

	@Test
	void rejectsDuplicatePlayerMembership() {
		GameState state = GameState.create(0, SessionPhase.IDLE, 0, SessionSettings.defaults(), List.of(
				duo("00000000-0000-0000-0000-000000000001", "00000000-0000-0000-0000-000000000011",
						"00000000-0000-0000-0000-000000000012", 100),
				duo("00000000-0000-0000-0000-000000000002", "00000000-0000-0000-0000-000000000013",
						"00000000-0000-0000-0000-000000000014", 100)
		));
		String json = codec.encode(state).replace(
				"00000000-0000-0000-0000-000000000013",
				"00000000-0000-0000-0000-000000000011"
		);

		assertEquals(StateCodecException.Kind.INVALID_STATE, assertThrows(
				StateCodecException.class, () -> codec.decode(json)
		).kind());
	}

	@Test
	void rejectsUnknownRootAndNestedFields() {
		String json = codec.encode(GameState.empty(SessionSettings.defaults()));

		StateCodecException rootFailure = assertThrows(
				StateCodecException.class, () -> codec.decode(json.replace("\"revision\": 0,", "\"revision\": 0,\n  \"extra\": true,"))
		);
		assertEquals("extra", rootFailure.field());

		StateCodecException nestedFailure = assertThrows(
				StateCodecException.class,
				() -> codec.decode(json.replace("\"tickOfflineDuos\": false,", "\"tickOfflineDuos\": false,\n    \"offlineTicks\": false,"))
		);
		assertEquals("roundSettings.offlineTicks", nestedFailure.field());
	}

	@Test
	void rejectsMalformedAndUnsupportedSchema() {
		assertEquals(StateCodecException.Kind.MALFORMED, assertThrows(
				StateCodecException.class, () -> codec.decode("{\"schemaVersion\": 1")
		).kind());

		String json = codec.encode(GameState.empty(SessionSettings.defaults()));
		StateCodecException failure = assertThrows(
			StateCodecException.class, () -> codec.decode(json.replace("\"schemaVersion\": 3", "\"schemaVersion\": 4"))
		);
		assertEquals(StateCodecException.Kind.UNSUPPORTED_SCHEMA, failure.kind());
	}

	@Test
	void roundTripsPrivateDeathNoticeAndReadsLegacySchemaWithoutBacklog() {
		UUID recipient = UUID.fromString("00000000-0000-0000-0000-000000000011");
		Notice notice = Notice.death(UUID.fromString("00000000-0000-0000-0000-000000000099"), recipient,
				2, UUID.fromString("00000000-0000-0000-0000-000000000012"), GameAction.DeathCause.FALL, 100, 80);
		GameState state = GameState.create(4, SessionPhase.PAUSED, 2, SessionSettings.defaults(), List.of(),
				Map.of(recipient, List.of(notice)));
		String json = codec.encode(state);
		assertEquals(state, codec.decode(json));
		assertTrue(json.contains("\"penaltyTicks\": 20"));

		String legacy = codec.encode(GameState.empty(SessionSettings.defaults()))
				.replace("\"schemaVersion\": 3", "\"schemaVersion\": 1")
				.replace("  \"noticesByPlayer\": {\n  },\n", "")
				.replace("  \"pendingPartnerDeaths\": [],\n", "");
		GameState oldState = codec.decode(legacy);
		assertTrue(oldState.noticesByPlayer().isEmpty());
		assertTrue(oldState.pendingPartnerDeaths().isEmpty());
		String schemaTwo = codec.encode(GameState.empty(SessionSettings.defaults()))
				.replace("\"schemaVersion\": 3", "\"schemaVersion\": 2")
				.replace("  \"pendingPartnerDeaths\": [],\n", "");
		assertTrue(codec.decode(schemaTwo).pendingPartnerDeaths().isEmpty());
	}

	@Test
	void roundTripsPendingPartnerDeathAndRejectsDuplicateTargets() {
		UUID target = UUID.randomUUID();
		PendingPartnerDeath marker = new PendingPartnerDeath(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), target);
		GameState state = GameState.create(8, SessionPhase.PAUSED, 2, SessionSettings.defaults(), List.of(), Map.of(),
				Map.of(target, marker));
		String json = codec.encode(state);
		assertEquals(state, codec.decode(json));
		assertTrue(json.contains("pendingPartnerDeaths"));
		String duplicate = json.replace("  ]\n}", "    , {\n      \"eventId\": \"" + marker.eventId()
				+ "\",\n      \"duoId\": \"" + marker.duoId() + "\",\n      \"victimId\": \"" + marker.victimId()
				+ "\",\n      \"targetId\": \"" + target + "\"\n    }\n  ]\n}");
		assertEquals(StateCodecException.Kind.INVALID_STATE, assertThrows(StateCodecException.class,
				() -> codec.decode(duplicate)).kind());
	}

	@Test
	void rejectsInvalidSettingsAndBalances() {
		String emptyState = codec.encode(GameState.empty(SessionSettings.defaults()));
		StateCodecException settingsFailure = assertThrows(
				StateCodecException.class, () -> codec.decode(emptyState.replace("\"maxSeconds\": 604800", "\"maxSeconds\": 10"))
		);
		assertEquals(StateCodecException.Kind.INVALID_STATE, settingsFailure.kind());

		GameState withDuo = GameState.create(0, SessionPhase.IDLE, 0, SessionSettings.defaults(), List.of(
				duo("00000000-0000-0000-0000-000000000001", "00000000-0000-0000-0000-000000000011",
						"00000000-0000-0000-0000-000000000012", 100)
		));
		String invalidBalance = codec.encode(withDuo).replace("\"remainingTicks\": 100", "\"remainingTicks\": -1");
		assertEquals(StateCodecException.Kind.INVALID_STATE, assertThrows(
				StateCodecException.class, () -> codec.decode(invalidBalance)
		).kind());
	}

	private static Duo duo(String id, String playerA, String playerB, long remainingTicks) {
		return new Duo(java.util.UUID.fromString(id), java.util.UUID.fromString(playerA),
				java.util.UUID.fromString(playerB), remainingTicks);
	}
}
