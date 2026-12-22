package com.decalf.sessioncore.application;

import com.decalf.sessioncore.domain.DecisionContext;
import com.decalf.sessioncore.domain.GameAction;
import com.decalf.sessioncore.domain.GameEngine;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.LifeTier;
import com.decalf.sessioncore.domain.LifeTierRules;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.Transition;
import com.decalf.sessioncore.domain.PlannedEffect;
import com.decalf.sessioncore.domain.RoleAssignment;
import com.decalf.sessioncore.domain.task.TaskAssignment;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Server-thread-confined application boundary for decisions, persistence and post-commit effects. */
public final class GameService {
	private final GameEngine engine;
	private final StateStore store;
	private final EffectSink effects;
	private final AuditSink audit;
	private final ThreadAccess threadAccess;
	private final Clock clock;
	private GameState committedState;
	private GameState visibleState;
	private GameState pendingCandidate;
	private RuntimeFault fault = RuntimeFault.NONE;
	private CriticalAction lastCriticalAction;
	private PendingAction pendingAction;
	private boolean executing;

	public GameService(GameState initialState, GameEngine engine, StateStore store, EffectSink effects,
			AuditSink audit, ThreadAccess threadAccess) {
		this(initialState, engine, store, effects, audit, threadAccess, Clock.systemUTC());
	}

	GameService(GameState initialState, GameEngine engine, StateStore store, EffectSink effects,
			AuditSink audit, ThreadAccess threadAccess, Clock clock) {
		this.committedState = Objects.requireNonNull(initialState, "initialState");
		this.visibleState = initialState;
		this.engine = Objects.requireNonNull(engine, "engine");
		this.store = Objects.requireNonNull(store, "store");
		this.effects = Objects.requireNonNull(effects, "effects");
		this.audit = Objects.requireNonNull(audit, "audit");
		this.threadAccess = Objects.requireNonNull(threadAccess, "threadAccess");
		this.clock = Objects.requireNonNull(clock, "clock");
	}

	public GameState state() {
		assertServerThread();
		return visibleState;
	}

	public GameState committedState() {
		assertServerThread();
		return committedState;
	}

	public boolean isDirty() {
		assertServerThread();
		return !visibleState.equals(committedState);
	}

	public boolean isFaulted() {
		assertServerThread();
		return fault != RuntimeFault.NONE;
	}

	public RuntimeFault fault() {
		assertServerThread();
		return fault;
	}

	public Optional<GameState> pendingCandidate() {
		assertServerThread();
		return Optional.ofNullable(pendingCandidate);
	}

	public Optional<CriticalAction> lastCriticalAction() {
		assertServerThread();
		return Optional.ofNullable(lastCriticalAction);
	}

	/** Replace the current dirty snapshot without changing its visible revision. */
	public void updateDirty(GameState dirtyState) {
		assertServerThread();
		ensureHealthy();
		Objects.requireNonNull(dirtyState, "dirtyState");
		if (dirtyState.revision() != visibleState.revision()) {
			throw new IllegalArgumentException("Dirty state must retain the visible revision");
		}
		visibleState = dirtyState;
	}

	public ActionResult execute(GameAction action, DecisionContext context, UUID actorId) {
		assertServerThread();
		Objects.requireNonNull(action, "action");
		Objects.requireNonNull(context, "context");
		if (executing) {
			return new ActionResult(Transition.Outcome.REJECTED, visibleState, Optional.empty(),
					"Reentrant game action rejected while another action is committing or publishing effects",
					false, false, Optional.empty());
		}
		executing = true;
		try {
			return executeSingle(action, context, actorId);
		} finally {
			executing = false;
		}
	}

	private ActionResult executeSingle(GameAction action, DecisionContext context, UUID actorId) {
		if (fault != RuntimeFault.NONE) {
			return ActionResult.blocked(visibleState, "Runtime is faulted: " + fault);
		}
		GameState before = visibleState;
		Transition transition = engine.apply(before, action, context);
		if (!transition.requiresCommit()) {
			if (transition.outcome() == Transition.Outcome.ACCEPTED) {
				long nextRevision;
				try {
					nextRevision = Math.incrementExact(before.revision());
				} catch (ArithmeticException overflow) {
					return new ActionResult(Transition.Outcome.REJECTED, before, Optional.empty(),
							"Visible revision cannot be incremented", false, false, Optional.empty());
				}
				if (transition.state().revision() != nextRevision) {
					return new ActionResult(Transition.Outcome.REJECTED, before, Optional.empty(),
							"Dirty transition must advance the visible revision exactly once", false, false, Optional.empty());
				}
				visibleState = transition.state();
			}
			return new ActionResult(transition.outcome(), visibleState, Optional.empty(), transition.message(), false, false, Optional.empty());
		}
		GameState candidate = transition.state();
		long expectedRevision;
		try {
			expectedRevision = Math.incrementExact(before.revision());
		} catch (ArithmeticException overflow) {
			return new ActionResult(Transition.Outcome.REJECTED, visibleState, Optional.empty(),
					"Visible revision cannot be incremented", false, false, Optional.empty());
		}
		if (candidate.revision() != expectedRevision || candidate.revision() <= committedState.revision()) {
			return new ActionResult(Transition.Outcome.REJECTED, visibleState, Optional.empty(),
					"Critical transition must advance the visible revision and exceed the last committed revision",
					false, false, Optional.empty());
		}

		StateStore.CommitResult save = store.commit(candidate);
		if (save instanceof StateStore.Confirmed confirmed && !confirmed.state().equals(candidate)) {
			pendingCandidate = candidate;
			fault = RuntimeFault.STORAGE_UNCERTAIN;
			return new ActionResult(Transition.Outcome.ACCEPTED, visibleState, Optional.of(candidate),
					"Store confirmed a different state; runtime faulted with disk outcome uncertain", false, true, Optional.empty());
		}
		if (save instanceof StateStore.Confirmed) {
			committedState = candidate;
			visibleState = candidate;
			pendingCandidate = null;
			CriticalAction metadata = new CriticalAction(UUID.randomUUID(), action, actorId,
					candidate.revision(), clock.instant(), transition.effects());
			lastCriticalAction = metadata;
			pendingAction = null;
			Optional<String> warning = Optional.empty();
			try {
				effects.apply(action, before, candidate, transition.effects());
			} catch (RuntimeException effectFailure) {
				warning = Optional.of("State committed; effect failed: " + safeMessage(effectFailure));
			}
			try {
				audit.append(auditEntry(metadata.timestamp(), metadata.actionId(), action, actorId,
						candidate.revision(), before, candidate, "COMMITTED"));
			} catch (Exception auditFailure) {
				warning = Optional.of(appendWarning(warning, "State committed; audit append failed: " + safeMessage(auditFailure)));
			}
			return new ActionResult(Transition.Outcome.ACCEPTED, candidate, Optional.empty(),
					transition.message(), true, false, warning);
		}

		pendingCandidate = candidate;
		pendingAction = new PendingAction(UUID.randomUUID(), action, actorId, before, candidate, clock.instant(),
				transition.effects());
		fault = save instanceof StateStore.Uncertain ? RuntimeFault.STORAGE_UNCERTAIN : RuntimeFault.STORAGE_FAILED;
		String reason = save instanceof StateStore.Uncommitted uncommitted ? uncommitted.reason()
				: ((StateStore.Uncertain) save).reason();
		return new ActionResult(Transition.Outcome.ACCEPTED, visibleState, Optional.of(candidate),
				"Candidate retained; runtime faulted: " + reason, false, true, Optional.empty());
	}

	/** Persist a dirty noncritical snapshot as a new revision. Unchanged snapshots never write. */
	public CheckpointResult checkpoint() {
		assertServerThread();
		if (fault != RuntimeFault.NONE) return new CheckpointResult(false, true, "Runtime is faulted: " + fault);
		if (!isDirty()) return new CheckpointResult(false, false, "State is clean");
		GameState candidate;
		try {
			long checkpointRevision = visibleState.revision() > committedState.revision()
					? visibleState.revision() : Math.incrementExact(committedState.revision());
			candidate = new GameState(checkpointRevision, visibleState.phase(), visibleState.sessionNumber(),
					visibleState.settings(), visibleState.duos(), visibleState.taskAssignmentsByDuo(),
					visibleState.noticesByPlayer(), visibleState.pendingPartnerDeaths(), visibleState.roleAssignment());
		} catch (RuntimeException invalid) {
			fault = RuntimeFault.STORAGE_FAILED;
			pendingCandidate = visibleState;
			return new CheckpointResult(false, true, "Dirty snapshot cannot be checkpointed: " + invalid.getClass().getSimpleName());
		}
		StateStore.CommitResult result = store.commit(candidate);
		if (result instanceof StateStore.Confirmed confirmed && confirmed.state().equals(candidate)) {
			committedState = candidate;
			visibleState = candidate;
			return new CheckpointResult(true, false, "Checkpoint committed");
		}
		pendingCandidate = candidate;
		fault = result instanceof StateStore.Uncertain ? RuntimeFault.STORAGE_UNCERTAIN : RuntimeFault.STORAGE_FAILED;
		String reason = result instanceof StateStore.Uncommitted noCommit ? noCommit.reason()
				: result instanceof StateStore.Uncertain uncertain ? uncertain.reason() : "Store confirmed a different state";
		return new CheckpointResult(false, true, "Checkpoint candidate retained: " + reason);
	}

	/** Retry storage without replaying effects. An uncertain result is inspected before another write. */
	public RetryResult retrySave() {
		assertServerThread();
		if (fault == RuntimeFault.NONE) return new RetryResult(RetryStatus.NOTHING_TO_RETRY, "Runtime has no storage fault");
		if (pendingCandidate == null) return new RetryResult(RetryStatus.BLOCKED, "Fault has no retained candidate");
		GameState candidate = pendingCandidate;
		if (fault == RuntimeFault.STORAGE_UNCERTAIN) {
			StateStore.LoadResult observed = store.load();
			if (observed instanceof StateStore.Loaded loaded && loaded.state().equals(candidate)) {
				return confirmRecoveredCandidate(candidate);
			}
			if (!(observed instanceof StateStore.Missing)
					&& !(observed instanceof StateStore.Loaded loaded && loaded.state().equals(committedState))) {
				return new RetryResult(RetryStatus.BLOCKED, "Disk state is not a known prior or candidate revision; operator recovery is required");
			}
		}
		StateStore.CommitResult result = store.commit(candidate);
		if (result instanceof StateStore.Confirmed confirmed && confirmed.state().equals(candidate)) {
			return confirmRecoveredCandidate(candidate);
		}
		fault = result instanceof StateStore.Uncertain ? RuntimeFault.STORAGE_UNCERTAIN : RuntimeFault.STORAGE_FAILED;
		return new RetryResult(RetryStatus.FAILED, result instanceof StateStore.Uncommitted noCommit
				? noCommit.reason() : result instanceof StateStore.Uncertain uncertain ? uncertain.reason()
				: "Store confirmed a different state");
	}

	private RetryResult confirmRecoveredCandidate(GameState candidate) {
		PendingAction original = pendingAction;
		if (original != null && candidate.phase() == SessionPhase.ACTIVE) {
			GameState paused;
			try {
				paused = new GameState(Math.incrementExact(candidate.revision()),
						SessionPhase.PAUSED, candidate.sessionNumber(),
						candidate.settings(), candidate.duos(), candidate.taskAssignmentsByDuo(),
						candidate.noticesByPlayer(), candidate.pendingPartnerDeaths(), candidate.roleAssignment());
			} catch (RuntimeException invalid) {
				fault = RuntimeFault.STORAGE_FAILED;
				return new RetryResult(RetryStatus.FAILED, "Could not construct PAUSED recovery state");
			}
			StateStore.CommitResult pauseSave = store.commit(paused);
			if (!(pauseSave instanceof StateStore.Confirmed confirmed) || !confirmed.state().equals(paused)) {
				pendingCandidate = paused;
				fault = pauseSave instanceof StateStore.Uncertain ? RuntimeFault.STORAGE_UNCERTAIN : RuntimeFault.STORAGE_FAILED;
				String reason = pauseSave instanceof StateStore.Uncommitted noCommit ? noCommit.reason()
						: pauseSave instanceof StateStore.Uncertain uncertain ? uncertain.reason()
						: "Store confirmed a different state";
				return new RetryResult(RetryStatus.FAILED, "Candidate confirmed but PAUSED recovery commit failed: " + reason);
			}
			candidate = paused;
		}
		committedState = candidate;
		visibleState = candidate;
		pendingCandidate = null;
		pendingAction = null;
		fault = RuntimeFault.NONE;
		if (original != null) {
			CriticalAction metadata = new CriticalAction(original.actionId(), original.action(), original.actorId(),
					candidate.revision(), original.timestamp(), original.effects());
			lastCriticalAction = metadata;
			try {
				audit.append(auditEntry(original.timestamp(), original.actionId(), original.action(), original.actorId(),
						candidate.revision(), original.before(), candidate, "COMMITTED_RECOVERED_NO_EFFECT_REPLAY"));
			} catch (Exception auditFailure) {
				return new RetryResult(RetryStatus.CONFIRMED,
						"Retained candidate confirmed; effects were not replayed; audit append failed: "
								+ safeMessage(auditFailure));
			}
		}
		return new RetryResult(RetryStatus.CONFIRMED, "Retained candidate confirmed; effects were not replayed");
	}

	/** Clean-stop checkpoint. It never writes while faulted and never writes an unchanged state. */
	public CheckpointResult shutdownSave() {
		assertServerThread();
		if (fault != RuntimeFault.NONE) return new CheckpointResult(false, true, "Faulted state preserved without shutdown write");
		return checkpoint();
	}

	private void ensureHealthy() {
		if (fault != RuntimeFault.NONE) throw new IllegalStateException("Runtime is faulted: " + fault);
	}

	private void assertServerThread() {
		if (!threadAccess.isCurrentThread()) throw new IllegalStateException("GameService must be accessed on the server thread");
	}

	private static String safeMessage(Throwable failure) {
		return failure.getClass().getSimpleName();
	}

	private static AuditSink.AuditEntry auditEntry(Instant timestamp, UUID actionId, GameAction action,
			UUID actorId, long revision, GameState before, GameState after, String outcome) {
		return new AuditSink.AuditEntry(timestamp, actionId, auditActionName(action), actorId, revision,
			outcome, auditDetails(action, before, after));
	}

	private static String auditActionName(GameAction action) {
		if (action instanceof GameAction.PairPlayers) return "DUO_PAIRED";
		if (action instanceof GameAction.AutoPairPlayers) return "DUOS_PAIRED";
		if (action instanceof GameAction.UnpairPlayer) return "DUO_UNPAIRED";
		if (action instanceof GameAction.AdjustTime) return "DUO_TIME_CHANGED";
		if (action instanceof GameAction.StartSession) return "SESSION_STARTED";
		if (action instanceof GameAction.PauseSession) return "SESSION_PAUSED";
		if (action instanceof GameAction.ResumeSession) return "SESSION_RESUMED";
		if (action instanceof GameAction.EndSession) return "SESSION_ENDED";
		if (action instanceof GameAction.ResetSessionCore) return "SESSIONCORE_RESET";
		if (action instanceof GameAction.PlayerDied) return "PLAYER_DIED";
		if (action instanceof GameAction.AcknowledgeNotices) return "NOTICES_ACKNOWLEDGED";
		if (action instanceof GameAction.ReconcilePartnerDeath) return "PARTNER_DEATH_RECONCILED";
		if (action instanceof GameAction.DistributeTasks) return "TASKS_DISTRIBUTED";
		if (action instanceof GameAction.RerollTask) return "TASK_REROLLED";
		if (action instanceof GameAction.SettleTask) return "TASK_SETTLED";
		if (action instanceof GameAction.BiomeObserved) return "BIOME_TASK_COMPLETED";
		if (action instanceof GameAction.DistributeRoles) return "ROLES_DISTRIBUTED";
		if (action instanceof GameAction.ClearRole) return "ROLES_CLEARED";
		return action.getClass().getSimpleName().replaceAll("(?<!^)([A-Z])", "_$1").toUpperCase(java.util.Locale.ROOT);
	}

	private static java.util.Map<String, Object> auditDetails(GameAction action, GameState before, GameState after) {
		java.util.Map<String, Object> details = new java.util.LinkedHashMap<>();
		if (action instanceof GameAction.DistributeRoles) {
			RoleAssignment role = after.roleAssignment();
			details.put("sessionNumber", after.sessionNumber());
			details.put("roleCount", role == null ? 0 : role.participantIds().size());
		} else if (action instanceof GameAction.PairPlayers pair) {
			Duo duo = after.duos().get(pair.duoId());
			details.put("duoId", pair.duoId().toString());
			details.put("playerA", pair.playerA().toString());
			details.put("playerB", pair.playerB().toString());
			if (duo != null) details.put("initialBalanceTicks", duo.remainingTicks());
		} else if (action instanceof GameAction.AutoPairPlayers autoPair) {
			details.put("requestedPlayerCount", autoPair.playerIds().size());
			details.put("createdDuoCount", Math.max(0, after.duos().size() - before.duos().size()));
		} else if (action instanceof GameAction.UnpairPlayer unpair) {
			Duo duo = before.findDuoByPlayer(unpair.playerId()).orElse(null);
			details.put("playerId", unpair.playerId().toString());
			if (duo != null) {
				details.put("duoId", duo.id().toString());
				details.put("removedBalanceTicks", duo.remainingTicks());
			}
		} else if (action instanceof GameAction.AdjustTime adjust) {
			Duo oldDuo = before.findDuoByPlayer(adjust.playerId()).orElse(null);
			Duo newDuo = after.findDuoByPlayer(adjust.playerId()).orElse(null);
			details.put("playerId", adjust.playerId().toString());
			details.put("operation", adjust.operation().name());
			details.put("requestedSeconds", adjust.seconds());
			if (oldDuo != null && newDuo != null) {
				details.put("duoId", oldDuo.id().toString());
				details.put("previousTicks", oldDuo.remainingTicks());
				details.put("newTicks", newDuo.remainingTicks());
				details.put("deltaTicks", newDuo.remainingTicks() - oldDuo.remainingTicks());
				details.put("previousTier", LifeTierRules.derive(oldDuo.remainingTicks(), before.settings()).name());
				details.put("newTier", LifeTierRules.derive(newDuo.remainingTicks(), after.settings()).name());
			}
		} else if (action instanceof GameAction.DistributeTasks) {
			details.put("sessionNumber", after.sessionNumber());
			details.put("newAssignmentCount", after.taskAssignmentsByDuo().values().stream()
					.filter(task -> task.sessionNumber() == after.sessionNumber())
					.filter(task -> {
						TaskAssignment old = before.taskAssignmentsByDuo().get(task.duoId());
						return old == null || !old.id().equals(task.id());
					}).count());
		} else if (action instanceof GameAction.RerollTask reroll) {
			TaskAssignment old = before.taskAssignmentsByDuo().get(reroll.duoId());
			TaskAssignment replacement = after.taskAssignmentsByDuo().get(reroll.duoId());
			details.put("duoId", reroll.duoId().toString());
			if (old != null) details.put("previousDefinitionId", old.definition().id());
			if (replacement != null) details.put("newDefinitionId", replacement.definition().id());
			details.put("previousAssignmentId", reroll.expectedAssignmentId().toString());
			if (replacement != null) details.put("newAssignmentId", replacement.id().toString());
		} else if (action instanceof GameAction.SettleTask settle) {
			Duo oldDuo = before.duos().get(settle.duoId());
			Duo newDuo = after.duos().get(settle.duoId());
			details.put("duoId", settle.duoId().toString());
			details.put("assignmentId", settle.expectedAssignmentId().toString());
			details.put("taskOutcome", settle.outcome().name());
			if (oldDuo != null && newDuo != null) {
				details.put("previousTicks", oldDuo.remainingTicks());
				details.put("newTicks", newDuo.remainingTicks());
				details.put("deltaTicks", newDuo.remainingTicks() - oldDuo.remainingTicks());
			}
		} else if (action instanceof GameAction.PlayerDied death) {
			details.put("eventId", death.eventId().toString());
			details.put("victimId", death.victimId().toString());
			details.put("cause", death.cause().name());
			death.creditedPlayerId().ifPresent(id -> details.put("creditedPlayerId", id.toString()));
			Duo oldDuo = before.findDuoByPlayer(death.victimId()).orElse(null);
			Duo newDuo = after.findDuoByPlayer(death.victimId()).orElse(null);
			if (oldDuo != null && newDuo != null) {
				details.put("duoId", oldDuo.id().toString());
				details.put("partnerId", oldDuo.playerA().equals(death.victimId())
						? oldDuo.playerB().toString() : oldDuo.playerA().toString());
				details.put("previousTicks", oldDuo.remainingTicks());
				details.put("newTicks", newDuo.remainingTicks());
				details.put("penaltyTicks", oldDuo.remainingTicks() - newDuo.remainingTicks());
			}
		} else if (action instanceof GameAction.ResetSessionCore) {
			details.put("previousSessionNumber", before.sessionNumber());
			details.put("previousPhase", before.phase().name());
			details.put("removedDuoCount", before.duos().size());
		} else if (action instanceof GameAction.EndSession) {
			details.put("sessionNumber", before.sessionNumber());
			details.put("failedTaskCount", after.taskAssignmentsByDuo().values().stream()
					.filter(task -> task.sessionNumber() == before.sessionNumber() && task.status() == com.decalf.sessioncore.domain.task.TaskStatus.FAILED).count());
			details.put("voidedTaskCount", after.taskAssignmentsByDuo().values().stream()
					.filter(task -> task.sessionNumber() == before.sessionNumber() && task.status() == com.decalf.sessioncore.domain.task.TaskStatus.VOIDED).count());
		} else if (action instanceof GameAction.BiomeObserved observed) {
			details.put("playerId", observed.playerId().toString());
			details.put("biomeKey", observed.biomeKey());
			Duo duo = after.findDuoByPlayer(observed.playerId()).orElse(null);
			if (duo != null) details.put("duoId", duo.id().toString());
		} else if (action instanceof GameAction.AcknowledgeNotices acknowledge) {
			details.put("recipientId", acknowledge.playerId().toString());
			details.put("noticeCount", acknowledge.noticeIds().size());
		} else if (action instanceof GameAction.ReconcilePartnerDeath reconcile) {
			details.put("targetId", reconcile.targetId().toString());
			details.put("eventId", reconcile.eventId().toString());
		} else if (action instanceof GameAction.ClearRole) {
			details.put("sessionNumber", before.sessionNumber());
			details.put("hadAssignment", before.roleAssignment() != null);
		} else if (action instanceof GameAction.StartSession || action instanceof GameAction.PauseSession
				|| action instanceof GameAction.ResumeSession) {
			details.put("sessionNumber", after.sessionNumber());
		} else {
			details.put("sessionNumber", after.sessionNumber());
		}
		return java.util.Map.copyOf(details);
	}

	private static String appendWarning(Optional<String> current, String next) {
		return current.map(value -> value + "; " + next).orElse(next);
	}

	public enum RuntimeFault { NONE, STORAGE_FAILED, STORAGE_UNCERTAIN }
	public enum RetryStatus { CONFIRMED, FAILED, BLOCKED, NOTHING_TO_RETRY }
	public record RetryResult(RetryStatus status, String message) { }
	public record CheckpointResult(boolean committed, boolean faulted, String message) { }
	private record PendingAction(UUID actionId, GameAction action, UUID actorId, GameState before,
			GameState candidate, Instant timestamp, java.util.List<PlannedEffect> effects) { }

	public record CriticalAction(UUID actionId, GameAction action, UUID actorId, long revision, Instant timestamp,
			java.util.List<PlannedEffect> effects) {
		public CriticalAction { effects = java.util.List.copyOf(effects); }
	}

	public record ActionResult(Transition.Outcome outcome, GameState state, Optional<GameState> pendingCandidate,
			String message, boolean committed, boolean runtimeFaulted, Optional<String> warning) {
		public ActionResult {
			Objects.requireNonNull(outcome, "outcome");
			Objects.requireNonNull(state, "state");
			Objects.requireNonNull(pendingCandidate, "pendingCandidate");
			Objects.requireNonNull(message, "message");
			Objects.requireNonNull(warning, "warning");
		}

		private static ActionResult blocked(GameState state, String message) {
			return new ActionResult(Transition.Outcome.REJECTED, state, Optional.empty(), message, false, true, Optional.empty());
		}
	}
}
