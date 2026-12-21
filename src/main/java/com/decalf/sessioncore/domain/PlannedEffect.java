package com.decalf.sessioncore.domain;

import java.util.Objects;
import java.util.UUID;

/** Platform-neutral effects proposed by an accepted transition. */
public sealed interface PlannedEffect permits PlannedEffect.ForcePartnerDeath, PlannedEffect.DeliverTaskAssignment,
		PlannedEffect.DeliverRole, PlannedEffect.EliminationLightning {
	record ForcePartnerDeath(UUID eventId, UUID duoId, UUID victimId, UUID targetId) implements PlannedEffect {
		public ForcePartnerDeath {
			Objects.requireNonNull(eventId, "eventId");
			Objects.requireNonNull(duoId, "duoId");
			Objects.requireNonNull(victimId, "victimId");
			Objects.requireNonNull(targetId, "targetId");
			if (victimId.equals(targetId)) throw new IllegalArgumentException("Death effect target must be the partner");
		}
	}

	record DeliverTaskAssignment(UUID assignmentId, UUID duoId, UUID playerA, UUID playerB) implements PlannedEffect {
		public DeliverTaskAssignment {
			Objects.requireNonNull(assignmentId, "assignmentId");
			Objects.requireNonNull(duoId, "duoId");
			Objects.requireNonNull(playerA, "playerA");
			Objects.requireNonNull(playerB, "playerB");
			if (playerA.equals(playerB)) throw new IllegalArgumentException("Task recipients must be distinct");
		}
	}

	record DeliverRole(UUID assignmentId) implements PlannedEffect {
		public DeliverRole { Objects.requireNonNull(assignmentId, "assignmentId"); }
	}

	record EliminationLightning(UUID eventId, UUID playerId) implements PlannedEffect {
		public EliminationLightning {
			Objects.requireNonNull(eventId, "eventId");
			Objects.requireNonNull(playerId, "playerId");
		}
	}
}
