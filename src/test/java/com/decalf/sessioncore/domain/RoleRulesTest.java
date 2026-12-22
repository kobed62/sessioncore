package com.decalf.sessioncore.domain;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RoleRulesTest {
	private static final UUID FIRST_DUO = UUID.fromString("00000000-0000-0000-0000-000000000101");
	private static final UUID SECOND_DUO = UUID.fromString("00000000-0000-0000-0000-000000000102");
	private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-000000000111");
	private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-000000000112");
	private static final UUID CHARLIE = UUID.fromString("00000000-0000-0000-0000-000000000113");
	private static final UUID DANA = UUID.fromString("00000000-0000-0000-0000-000000000114");
	private static final UUID ASSIGNMENT = UUID.fromString("00000000-0000-0000-0000-000000000121");
	private final RoleRules rules = new RoleRules();

	@Test
	void distributesOneBoogeymanTwoSocietyMembersAndNormalRolesTogether() {
		RoleAssignment assignment = rules.distribute(1, twoDuos(), ASSIGNMENT).orElseThrow();

		assertEquals(Set.of(ALICE, BOB, CHARLIE, DANA), assignment.participantIds());
		assertEquals(2, assignment.societyMemberIds().size());
		assertFalse(assignment.societyMemberIds().contains(assignment.boogeymanId()));
		assertFalse(assignment.societyCodeword().isBlank());
		assertEquals(1, assignment.participantIds().stream()
				.filter(player -> assignment.roleFor(player).equals("A normal player")).count());
		UUID societyOne = assignment.societyMemberIds().iterator().next();
		UUID societyTwo = assignment.societyMemberIds().stream().filter(player -> !player.equals(societyOne)).findFirst().orElseThrow();
		assertNotEquals(duoFor(societyOne, twoDuos()), duoFor(societyTwo, twoDuos()));
		assertEquals("The Boogeyman", assignment.roleFor(assignment.boogeymanId()));
		assertTrue(assignment.societyMemberIds().stream().allMatch(player ->
				assignment.roleFor(player).equals("Part of the Secret Society")));
	}

	@Test
	void sameDistributionInputProducesSamePrivateAssignments() {
		assertEquals(rules.distribute(1, twoDuos(), ASSIGNMENT), rules.distribute(1, twoDuos(), ASSIGNMENT));
	}

	@Test
	void requiresTwoEligibleDuosAndRevokesWhenSpecialMemberIsEliminated() {
		assertTrue(rules.distribute(1, Map.of(FIRST_DUO, duoOne()), ASSIGNMENT).isEmpty());
		RoleAssignment assignment = rules.distribute(1, twoDuos(), ASSIGNMENT).orElseThrow();
		assertTrue(rules.revokeIneligible(assignment, twoDuos()).isPresent());
		UUID affected = assignment.memberIds().iterator().next();
		Map<UUID, Duo> eliminated = twoDuos().entrySet().stream().collect(java.util.stream.Collectors.toMap(
				Map.Entry::getKey, entry -> entry.getValue().playerA().equals(affected) || entry.getValue().playerB().equals(affected)
						? new Duo(entry.getKey(), entry.getValue().playerA(), entry.getValue().playerB(), 0) : entry.getValue()));
		assertTrue(rules.revokeIneligible(assignment, eliminated).isEmpty());
	}

	private static Map<UUID, Duo> twoDuos() {
		return Map.of(FIRST_DUO, duoOne(), SECOND_DUO, new Duo(SECOND_DUO, CHARLIE, DANA, 100));
	}

	private static Duo duoOne() { return new Duo(FIRST_DUO, ALICE, BOB, 100); }

	private static UUID duoFor(UUID player, Map<UUID, Duo> duos) {
		return duos.values().stream().filter(duo -> duo.playerA().equals(player) || duo.playerB().equals(player))
				.map(Duo::id).findFirst().orElseThrow();
	}
}
