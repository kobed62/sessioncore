package com.decalf.sessioncore.domain;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Durable, recipient-private notice data. It is not a source of gameplay state. */
public record Notice(UUID id, UUID recipientId, UUID eventId, int sessionNumber, Kind kind,
		Optional<UUID> victimId, Optional<GameAction.DeathCause> cause, long penaltyTicks,
		long balanceBeforeTicks, long balanceAfterTicks, long omittedCount) {
	public static final int MAX_BACKLOG_PER_PLAYER = 100;

	public Notice {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(recipientId, "recipientId");
		Objects.requireNonNull(eventId, "eventId");
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(victimId, "victimId");
		Objects.requireNonNull(cause, "cause");
		if (sessionNumber <= 0) throw new IllegalArgumentException("Notice session number must be positive");
		if (penaltyTicks < 0 || balanceBeforeTicks < 0 || balanceAfterTicks < 0 || omittedCount < 0) {
			throw new IllegalArgumentException("Notice values cannot be negative");
		}
		if (kind == Kind.DEATH) {
			if (victimId.isEmpty() || cause.isEmpty() || omittedCount != 0
					|| balanceAfterTicks > balanceBeforeTicks || penaltyTicks != balanceBeforeTicks - balanceAfterTicks) {
				throw new IllegalArgumentException("Death notice details are inconsistent");
			}
		} else if (victimId.isPresent() || cause.isPresent() || penaltyTicks != 0
				|| balanceBeforeTicks != 0 || balanceAfterTicks != 0 || omittedCount == 0) {
			throw new IllegalArgumentException("Overflow summary details are inconsistent");
		}
	}

	public static Notice death(UUID eventId, UUID recipientId, int sessionNumber, UUID victimId,
			GameAction.DeathCause cause, long balanceBeforeTicks, long balanceAfterTicks) {
		UUID id = stableId(eventId + ":notice:" + recipientId);
		return new Notice(id, recipientId, eventId, sessionNumber, Kind.DEATH, Optional.of(victimId),
				Optional.of(cause), balanceBeforeTicks - balanceAfterTicks, balanceBeforeTicks,
				balanceAfterTicks, 0);
	}

	public static Notice overflow(UUID recipientId, int sessionNumber, UUID anchorId, long omittedCount) {
		return new Notice(stableId("notice-overflow:" + recipientId + ":" + anchorId), recipientId, anchorId,
				sessionNumber, Kind.OVERFLOW_SUMMARY, Optional.empty(), Optional.empty(), 0, 0, 0, omittedCount);
	}

	public Notice withOmittedCount(long count) {
		if (kind != Kind.OVERFLOW_SUMMARY) throw new IllegalStateException("Only summary notices can be updated");
		return new Notice(id, recipientId, eventId, sessionNumber, kind, victimId, cause,
				penaltyTicks, balanceBeforeTicks, balanceAfterTicks, count);
	}

	private static UUID stableId(String value) {
		return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
	}

	public enum Kind { DEATH, OVERFLOW_SUMMARY }
}
