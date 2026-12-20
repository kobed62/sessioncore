package com.decalf.sessioncore.domain;

import java.util.UUID;

final class DomainTestFixtures {
	static final UUID DUO_ONE = UUID.fromString("00000000-0000-0000-0000-000000000001");
	static final UUID DUO_TWO = UUID.fromString("00000000-0000-0000-0000-000000000002");
	static final UUID PLAYER_A = UUID.fromString("00000000-0000-0000-0000-000000000011");
	static final UUID PLAYER_B = UUID.fromString("00000000-0000-0000-0000-000000000012");
	static final UUID PLAYER_C = UUID.fromString("00000000-0000-0000-0000-000000000013");
	static final UUID PLAYER_D = UUID.fromString("00000000-0000-0000-0000-000000000014");
	static final SessionSettings SETTINGS = SessionSettings.defaults();

	private DomainTestFixtures() {
	}

	static Duo duo(UUID id, UUID playerA, UUID playerB, long remainingTicks) {
		return new Duo(id, playerA, playerB, remainingTicks);
	}
}
