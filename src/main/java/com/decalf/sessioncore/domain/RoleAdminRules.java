package com.decalf.sessioncore.domain;

import java.util.Objects;

/** Producer initiated role replacement and revocation. Role policy remains pinned to the round. */
public final class RoleAdminRules {
	private final RoleRules roleRules = new RoleRules();

	public Transition distribute(GameState state, GameAction.DistributeRoles action) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		if (state.phase() != SessionPhase.ACTIVE)
			return Transition.rejected(state, "Roles can be distributed only during an ACTIVE session");
		RoleAssignment assignment = roleRules.distribute(state.sessionNumber(), state.duos(), action.assignmentId()).orElse(null);
		if (assignment == null) return Transition.rejected(state, "Role distribution requires at least two eligible duos");
		long revision;
		try { revision = Math.incrementExact(state.revision()); }
		catch (ArithmeticException overflow) { return Transition.rejected(state, "Revision cannot be incremented"); }
		GameState changed = new GameState(revision, state.phase(), state.sessionNumber(), state.settings(), state.duos(),
				state.taskAssignmentsByDuo(), state.noticesByPlayer(), state.pendingPartnerDeaths(), assignment);
		return Transition.accepted(changed, "Roles distributed", java.util.List.of(new PlannedEffect.DeliverRole(assignment.id())));
	}

	public Transition clear(GameState state) {
		Objects.requireNonNull(state, "state");
		if (state.phase() != SessionPhase.ACTIVE && state.phase() != SessionPhase.PAUSED)
			return Transition.rejected(state, "Roles can be cleared only during ACTIVE or PAUSED sessions");
		if (state.roleAssignment() == null) return Transition.noChange(state, "No current role assignment");
		long revision;
		try { revision = Math.incrementExact(state.revision()); }
		catch (ArithmeticException overflow) { return Transition.rejected(state, "Revision cannot be incremented"); }
		GameState changed = new GameState(revision, state.phase(), state.sessionNumber(), state.settings(), state.duos(),
				state.taskAssignmentsByDuo(), state.noticesByPlayer(), state.pendingPartnerDeaths(), null);
		return Transition.accepted(changed, "Current role cleared");
	}
}
