package com.decalf.sessioncore.domain;

import com.decalf.sessioncore.domain.task.TaskAssignment;
import com.decalf.sessioncore.domain.task.TaskRules;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Applies the shared consequences of becoming ineligible across every state transition. */
public final class EligibilityRules {
	private EligibilityRules() { }

	public static Snapshot reconcile(GameState before, SessionPhase phase, Map<UUID, Duo> duos,
			Map<UUID, TaskAssignment> assignments) {
		Set<UUID> ineligibleDuoIds = new HashSet<>();
		for (Duo duo : duos.values()) if (duo.remainingTicks() == 0) ineligibleDuoIds.add(duo.id());
		for (TaskAssignment assignment : assignments.values()) {
			if (!duos.containsKey(assignment.duoId())) ineligibleDuoIds.add(assignment.duoId());
		}
		Map<UUID, TaskAssignment> cleanedAssignments = TaskRules.voidPendingAssignments(assignments, ineligibleDuoIds);
		RoleAssignment role = phase == SessionPhase.ACTIVE || phase == SessionPhase.PAUSED
				? new RoleRules().revokeIneligible(before.roleAssignment(), duos).orElse(null) : null;
		return new Snapshot(Map.copyOf(duos), cleanedAssignments, role);
	}

	public static Snapshot reconcile(GameState state) {
		return reconcile(state, state.phase(), state.duos(), state.taskAssignmentsByDuo());
	}

	public record Snapshot(Map<UUID, Duo> duos, Map<UUID, TaskAssignment> assignments, RoleAssignment role) { }
}
