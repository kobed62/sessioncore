package com.decalf.sessioncore.domain;

import java.util.Objects;
import java.util.UUID;

/** Platform-neutral effects proposed by an accepted transition. */
public sealed interface PlannedEffect permits PlannedEffect.ForcePartnerDeath {
	record ForcePartnerDeath(UUID eventId, UUID duoId, UUID victimId, UUID targetId) implements PlannedEffect {
		public ForcePartnerDeath {
			Objects.requireNonNull(eventId, "eventId");
			Objects.requireNonNull(duoId, "duoId");
			Objects.requireNonNull(victimId, "victimId");
			Objects.requireNonNull(targetId, "targetId");
			if (victimId.equals(targetId)) throw new IllegalArgumentException("Death effect target must be the partner");
		}
	}
}
