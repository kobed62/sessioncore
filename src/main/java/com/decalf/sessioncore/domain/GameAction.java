package com.decalf.sessioncore.domain;

import java.util.Objects;
import java.util.UUID;
import java.util.Set;
import java.util.Optional;
import java.util.OptionalLong;

public sealed interface GameAction
		permits GameAction.PairPlayers, GameAction.StartSession, GameAction.PauseSession,
		GameAction.ResumeSession, GameAction.EndSession, GameAction.AdvanceTick,
		GameAction.AdjustTime, GameAction.UnpairPlayer, GameAction.PlayerDied, GameAction.AcknowledgeNotices,
		GameAction.ReconcilePartnerDeath {

	record PairPlayers(UUID duoId, UUID playerA, UUID playerB, OptionalLong initialBalanceTicks) implements GameAction {
		public PairPlayers(UUID duoId, UUID playerA, UUID playerB) {
			this(duoId, playerA, playerB, OptionalLong.empty());
		}

		public PairPlayers {
			Objects.requireNonNull(duoId, "duoId");
			Objects.requireNonNull(playerA, "playerA");
			Objects.requireNonNull(playerB, "playerB");
			Objects.requireNonNull(initialBalanceTicks, "initialBalanceTicks");
		}
	}

	record AdjustTime(UUID playerId, TimeOperation operation, long seconds) implements GameAction {
		public AdjustTime {
			Objects.requireNonNull(playerId, "playerId");
			Objects.requireNonNull(operation, "operation");
		}
	}

	record UnpairPlayer(UUID playerId) implements GameAction {
		public UnpairPlayer { Objects.requireNonNull(playerId, "playerId"); }
	}

	record PlayerDied(UUID eventId, UUID victimId, DeathCause cause, Optional<UUID> creditedPlayerId,
			DeathOrigin origin, Set<UUID> onlinePlayers) implements GameAction {
		public PlayerDied {
			Objects.requireNonNull(eventId, "eventId");
			Objects.requireNonNull(victimId, "victimId");
			Objects.requireNonNull(cause, "cause");
			Objects.requireNonNull(creditedPlayerId, "creditedPlayerId");
			Objects.requireNonNull(origin, "origin");
			onlinePlayers = Set.copyOf(Objects.requireNonNull(onlinePlayers, "onlinePlayers"));
		}
	}

	record AcknowledgeNotices(UUID playerId, Set<UUID> noticeIds) implements GameAction {
		public AcknowledgeNotices {
			Objects.requireNonNull(playerId, "playerId");
			noticeIds = Set.copyOf(Objects.requireNonNull(noticeIds, "noticeIds"));
		}
	}

	record ReconcilePartnerDeath(UUID targetId, UUID eventId) implements GameAction {
		public ReconcilePartnerDeath {
			Objects.requireNonNull(targetId, "targetId");
			Objects.requireNonNull(eventId, "eventId");
		}
	}

	record StartSession() implements GameAction {
	}

	record PauseSession() implements GameAction {
	}

	record ResumeSession() implements GameAction {
	}

	record EndSession() implements GameAction {
	}

	record AdvanceTick(Set<UUID> onlinePlayers) implements GameAction {
		public AdvanceTick {
			onlinePlayers = Set.copyOf(Objects.requireNonNull(onlinePlayers, "onlinePlayers"));
		}
	}

	enum TimeOperation { ADD, SET, SUBTRACT }

	enum DeathCause { PLAYER, PROJECTILE, FALL, FIRE, DROWNING, EXPLOSION, VOID, OTHER }

	enum DeathOrigin { NATURAL, SESSIONCORE_FORCED }
}
