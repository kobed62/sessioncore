package com.decalf.sessioncore.domain;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import com.decalf.sessioncore.domain.task.TaskRules;
import com.decalf.sessioncore.domain.task.TaskRules.PvpKillUpdate;

/** Pure settlement for one normalized death observation. */
public final class DeathRules {
	private final NoticeRules noticeRules;

	public DeathRules() { this(new NoticeRules()); }

	DeathRules(NoticeRules noticeRules) { this.noticeRules = Objects.requireNonNull(noticeRules, "noticeRules"); }

	public Transition playerDied(GameState state, GameAction.PlayerDied action) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		if (action.origin() != GameAction.DeathOrigin.NATURAL) {
			return Transition.noChange(state, "Synthetic SessionCore death ignored");
		}
		if (state.phase() != SessionPhase.ACTIVE) {
			return Transition.noChange(state, "Death has no SessionCore penalty outside an active session");
		}
		Duo duo = state.duos().values().stream()
				.filter(candidate -> candidate.playerA().equals(action.victimId())
						|| candidate.playerB().equals(action.victimId()))
				.findFirst().orElse(null);
		if (duo == null) return Transition.noChange(state, "Unpaired player death has no SessionCore penalty");
		if (duo.remainingTicks() == 0) return Transition.noChange(state, "Eliminated duo receives no further death penalty");
		boolean verifiedPlayerDamage = action.cause() == GameAction.DeathCause.PLAYER
				|| action.cause() == GameAction.DeathCause.PROJECTILE;
		Duo attackerDuo = (verifiedPlayerDamage ? action.creditedPlayerId() : java.util.Optional.<UUID>empty())
				.filter(id -> !id.equals(action.victimId())).flatMap(id ->
				state.duos().values().stream().filter(candidate -> candidate.playerA().equals(id)
						|| candidate.playerB().equals(id)).findFirst()).orElse(null);
		if (attackerDuo != null && (attackerDuo.id().equals(duo.id()) || attackerDuo.remainingTicks() == 0)) {
			attackerDuo = null;
		}

		long nextRevision;
		try {
			nextRevision = Math.incrementExact(state.revision());
		} catch (ArithmeticException overflow) {
			return Transition.rejected(state, "Revision cannot be incremented");
		}
		long penalty = state.settings().deathPenaltyTicks();
		long remaining = TimeRules.subtractTicks(duo.remainingTicks(), penalty);
		Map<UUID, Duo> duos = new HashMap<>(state.duos());
		duos.put(duo.id(), new Duo(duo.id(), duo.playerA(), duo.playerB(), remaining));
		Map<UUID, List<Notice>> notices = noticeRules.appendDeathNotices(state, action, duo,
				duo.remainingTicks(), remaining);
		UUID partnerId = duo.playerA().equals(action.victimId()) ? duo.playerB() : duo.playerA();
		Map<UUID, PendingPartnerDeath> pendingDeaths = new HashMap<>(state.pendingPartnerDeaths());
		PendingPartnerDeath pending = new PendingPartnerDeath(action.eventId(), duo.id(), action.victimId(), partnerId);
		pendingDeaths.putIfAbsent(partnerId, pending);
		Map<UUID, com.decalf.sessioncore.domain.task.TaskAssignment> assignments = state.taskAssignmentsByDuo();
		boolean taskCompleted = false;
		if (attackerDuo != null) {
			PvpKillUpdate taskUpdate = new TaskRules().applyPvpKill(state, duos, assignments, attackerDuo.id());
			duos = new HashMap<>(taskUpdate.duos());
			assignments = taskUpdate.assignments();
			taskCompleted = taskUpdate.completed();
		}
		EligibilityRules.Snapshot eligibility = EligibilityRules.reconcile(state, state.phase(), duos, assignments);
		GameState settled = new GameState(nextRevision, state.phase(), state.sessionNumber(), state.settings(), eligibility.duos(),
				eligibility.assignments(), notices, pendingDeaths, eligibility.role());
		List<PlannedEffect> effects = new java.util.ArrayList<>();
		if (remaining == 0) effects.add(new PlannedEffect.EliminationLightning(action.eventId(), action.victimId()));
		if (action.onlinePlayers().contains(partnerId))
			effects.add(new PlannedEffect.ForcePartnerDeath(action.eventId(), duo.id(), action.victimId(), partnerId));
		String message = "Death penalty " + (duo.remainingTicks() - remaining) + " ticks; duo balance "
				+ duo.remainingTicks() + " -> " + remaining + " ticks"
				+ (taskCompleted ? "; opposing duo task completed" : "");
		return Transition.accepted(settled, message, effects);
	}
}
