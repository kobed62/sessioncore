package com.decalf.sessioncore.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class NoticeRulesTest {
	private static final UUID DUO_ID = UUID.randomUUID();
	private static final UUID ALICE = UUID.randomUUID();
	private static final UUID BOB = UUID.randomUUID();
	private static final SessionSettings SETTINGS = SessionSettings.fromSeconds(4, 10, 4, 2, 1, false,
			EliminationPolicy.STATUS_ONLY, RoleKind.BOOGEYMAN);
	private final NoticeRules rules = new NoticeRules();

	@Test
	void deathNoticesArePrivatePerRecipientAndCarryRoundCauseAndActualValues() {
		GameState state = state(Map.of());
		GameAction.PlayerDied action = death(UUID.randomUUID());
		Map<UUID, List<Notice>> notices = rules.appendDeathNotices(state, action,
				state.duos().get(DUO_ID), 100, 80);
		Notice alice = notices.get(ALICE).getFirst();
		Notice bob = notices.get(BOB).getFirst();
		assertNotEquals(alice.id(), bob.id());
		assertEquals(ALICE, alice.recipientId());
		assertEquals(BOB, bob.recipientId());
		assertEquals(1, alice.sessionNumber());
		assertEquals(GameAction.DeathCause.FALL, alice.cause().orElseThrow());
		assertEquals(ALICE, alice.victimId().orElseThrow());
		assertEquals(20, alice.penaltyTicks());
		assertEquals(100, alice.balanceBeforeTicks());
		assertEquals(80, alice.balanceAfterTicks());
	}

	@Test
	void overflowKeepsBacklogBoundedAndAddsAnExplicitSummaryCount() {
		GameState state = state(Map.of());
		Map<UUID, List<Notice>> backlog = Map.of();
		for (int index = 0; index < 102; index++) {
			GameAction.PlayerDied action = death(UUID.nameUUIDFromBytes(("event-" + index).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
			backlog = rules.appendDeathNotices(state, action, state.duos().get(DUO_ID), 100, 80);
			state = stateWithNotices(backlog);
		}
		for (UUID recipient : List.of(ALICE, BOB)) {
			List<Notice> notices = backlog.get(recipient);
			assertEquals(Notice.MAX_BACKLOG_PER_PLAYER, notices.size());
			Notice summary = notices.stream().filter(notice -> notice.kind() == Notice.Kind.OVERFLOW_SUMMARY)
					.findFirst().orElseThrow();
			assertEquals(3, summary.omittedCount());
		}
	}

	@Test
	void acknowledgmentIsRecipientScopedIdempotentAndDoesNotChangeBalance() {
		GameState state = state(Map.of());
		Map<UUID, List<Notice>> notices = rules.appendDeathNotices(state, death(UUID.randomUUID()),
				state.duos().get(DUO_ID), 100, 80);
		GameState withNotices = stateWithNotices(notices);
		UUID noticeId = notices.get(ALICE).getFirst().id();
		Transition ack = new GameEngine().apply(withNotices,
				new GameAction.AcknowledgeNotices(ALICE, Set.of(noticeId)),
				DecisionContext.usingCurrentSettings(withNotices));
		assertEquals(Transition.Outcome.ACCEPTED, ack.outcome());
		assertFalse(ack.requiresCommit());
		assertFalse(ack.state().noticesByPlayer().containsKey(ALICE));
		assertEquals(notices.get(BOB), ack.state().noticesByPlayer().get(BOB));
		assertEquals(withNotices.duos(), ack.state().duos());
		Transition duplicate = new GameEngine().apply(ack.state(),
				new GameAction.AcknowledgeNotices(ALICE, Set.of(noticeId)),
				DecisionContext.usingCurrentSettings(ack.state()));
		assertEquals(Transition.Outcome.NO_CHANGE, duplicate.outcome());
	}

	@Test
	void unknownRecipientCannotAcknowledgeAnotherPlayersNotice() {
		GameState state = state(Map.of());
		Map<UUID, List<Notice>> notices = rules.appendDeathNotices(state, death(UUID.randomUUID()),
				state.duos().get(DUO_ID), 100, 80);
		GameState withNotices = stateWithNotices(notices);
		Transition result = new GameEngine().apply(withNotices,
				new GameAction.AcknowledgeNotices(BOB, Set.of(notices.get(ALICE).getFirst().id())),
				DecisionContext.usingCurrentSettings(withNotices));
		assertEquals(Transition.Outcome.NO_CHANGE, result.outcome());
		assertEquals(withNotices.noticesByPlayer(), result.state().noticesByPlayer());
	}

	private static GameState state(Map<UUID, List<Notice>> notices) {
		return GameState.create(0, SessionPhase.ACTIVE, 1, SETTINGS,
				List.of(new Duo(DUO_ID, ALICE, BOB, 100)), notices);
	}

	private static GameState stateWithNotices(Map<UUID, List<Notice>> notices) {
		return state(notices);
	}

	private static GameAction.PlayerDied death(UUID eventId) {
		return new GameAction.PlayerDied(eventId, ALICE, GameAction.DeathCause.FALL, Optional.empty(),
				GameAction.DeathOrigin.NATURAL, Set.of(ALICE));
	}
}
