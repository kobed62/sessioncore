package com.decalf.sessioncore.domain;

import java.util.Objects;
import java.util.UUID;

/** Durable intent to enforce the other half of an accepted shared-life death. */
public record PendingPartnerDeath(UUID eventId, UUID duoId, UUID victimId, UUID targetId) {
	public PendingPartnerDeath {
		Objects.requireNonNull(eventId, "eventId");
		Objects.requireNonNull(duoId, "duoId");
		Objects.requireNonNull(victimId, "victimId");
		Objects.requireNonNull(targetId, "targetId");
		if (victimId.equals(targetId)) throw new IllegalArgumentException("Death target must be the victim's partner");
	}
}
