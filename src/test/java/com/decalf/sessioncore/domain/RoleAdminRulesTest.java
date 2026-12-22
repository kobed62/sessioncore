package com.decalf.sessioncore.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RoleAdminRulesTest {
	private static final UUID FIRST_DUO = UUID.randomUUID();
	private static final UUID SECOND_DUO = UUID.randomUUID();
	private static final UUID PLAYER_A = UUID.randomUUID();
	private static final UUID PLAYER_B = UUID.randomUUID();
	private static final UUID PLAYER_C = UUID.randomUUID();
	private static final UUID PLAYER_D = UUID.randomUUID();
	private final RoleAdminRules rules = new RoleAdminRules();

	@Test
	void distributesAllRolesTogetherOnlyDuringActiveSession() {
		GameState active = state(SessionPhase.ACTIVE);
		Transition distributed = rules.distribute(active, new GameAction.DistributeRoles(UUID.randomUUID()));

		assertEquals(Transition.Outcome.ACCEPTED, distributed.outcome());
		assertEquals(3, distributed.state().roleAssignment().memberIds().size());
		assertEquals(Set.of(PLAYER_A, PLAYER_B, PLAYER_C, PLAYER_D), distributed.state().roleAssignment().participantIds());
		assertInstanceOf(PlannedEffect.DeliverRole.class, distributed.effects().getFirst());
		assertEquals(Transition.Outcome.REJECTED,
				rules.distribute(state(SessionPhase.PAUSED), new GameAction.DistributeRoles(UUID.randomUUID())).outcome());
		assertEquals(Transition.Outcome.REJECTED,
				rules.distribute(GameState.empty(DomainTestFixtures.SETTINGS),
						new GameAction.DistributeRoles(UUID.randomUUID())).outcome());
	}

	private static GameState state(SessionPhase phase) {
		return GameState.create(0, phase, 1, DomainTestFixtures.SETTINGS, List.of(
				new Duo(FIRST_DUO, PLAYER_A, PLAYER_B, 100),
				new Duo(SECOND_DUO, PLAYER_C, PLAYER_D, 100)));
	}
}
