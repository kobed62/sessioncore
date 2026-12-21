package com.decalf.sessioncore.domain.task;

import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.GameAction;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.EligibilityRules;
import com.decalf.sessioncore.domain.LifeTier;
import com.decalf.sessioncore.domain.LifeTierRules;
import com.decalf.sessioncore.domain.PlannedEffect;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.SessionSettings;
import com.decalf.sessioncore.domain.TimeRules;
import com.decalf.sessioncore.domain.Transition;

import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Pure, reproducible assignment selection for session start. */
public final class TaskRules {
	public Transition assignToDuo(GameState state, GameAction.AssignTask action, Optional<TaskCatalog> catalog) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		if (!isMutablePhase(state.phase())) return Transition.rejected(state, "Tasks can be assigned only while ACTIVE or PAUSED");
		Duo duo = state.duos().get(action.duoId());
		if (duo == null) return Transition.rejected(state, "Duo does not exist");
		if (duo.remainingTicks() == 0) return Transition.rejected(state, "Eliminated duos cannot receive a task");
		TaskAssignment existing = state.taskAssignmentsByDuo().get(duo.id());
		if (isCurrentPending(existing, state)) return Transition.rejected(state, "Duo already has a pending task; reroll or settle it first");
		if (catalog.isEmpty()) return Transition.rejected(state, "A valid task catalog is required");
		if (assignmentIdInUse(state, action.assignmentId())) return Transition.rejected(state, "Assignment ID is already in use");
		TaskDefinition definition = select(catalog.orElseThrow(), action.assignmentId().toString());
		TaskAssignment assignment = new TaskAssignment(action.assignmentId(), duo.id(), state.sessionNumber(), definition,
				TaskStatus.PENDING, 0);
		Map<UUID, TaskAssignment> assignments = new HashMap<>(state.taskAssignmentsByDuo());
		assignments.put(duo.id(), assignment);
		long revision = nextRevision(state);
		if (revision < 0) return Transition.rejected(state, "Revision cannot be incremented");
		GameState changed = withTasks(state, revision, state.phase(), state.duos(), assignments);
		return Transition.accepted(changed, "Task assigned to duo", List.of(delivery(duo, assignment)));
	}

	public Transition reroll(GameState state, GameAction.RerollTask action, Optional<TaskCatalog> catalog) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		if (!isMutablePhase(state.phase())) return Transition.rejected(state, "Tasks can be rerolled only while ACTIVE or PAUSED");
		Duo duo = state.duos().get(action.duoId());
		if (duo == null) return Transition.rejected(state, "Duo does not exist");
		if (duo.remainingTicks() == 0) return Transition.rejected(state, "Eliminated duos cannot reroll a task");
		TaskAssignment existing = state.taskAssignmentsByDuo().get(duo.id());
		if (existing == null || existing.sessionNumber() != state.sessionNumber()) return Transition.rejected(state, "Duo has no current task");
		if (!existing.id().equals(action.expectedAssignmentId())) return Transition.rejected(state, "Task changed; reroll request is stale");
		if (existing.status() != TaskStatus.PENDING) return Transition.rejected(state, "Only a pending task can be rerolled");
		if (catalog.isEmpty()) return Transition.rejected(state, "A valid task catalog is required");
		if (action.replacementAssignmentId().equals(existing.id()) || assignmentIdInUse(state, action.replacementAssignmentId())) {
			return Transition.rejected(state, "Replacement assignment ID is already in use");
		}
		List<TaskDefinition> alternatives = catalog.orElseThrow().definitions().stream()
				.filter(definition -> !definition.id().equals(existing.definition().id()))
				.sorted(Comparator.comparing(TaskDefinition::id)).toList();
		if (alternatives.isEmpty()) return Transition.rejected(state, "No alternative task is available for reroll");
		long selection = stableHash("sessioncore-task-reroll-v1:" + action.replacementAssignmentId());
		TaskDefinition definition = alternatives.get((int) Long.remainderUnsigned(selection, alternatives.size()));
		TaskAssignment replacement = new TaskAssignment(action.replacementAssignmentId(), duo.id(), state.sessionNumber(),
				definition, TaskStatus.PENDING, 0);
		Map<UUID, TaskAssignment> assignments = new HashMap<>(state.taskAssignmentsByDuo());
		assignments.put(duo.id(), replacement);
		long revision = nextRevision(state);
		if (revision < 0) return Transition.rejected(state, "Revision cannot be incremented");
		GameState changed = withTasks(state, revision, state.phase(), state.duos(), assignments);
		return Transition.accepted(changed, "Task rerolled; previous assignment " + existing.id()
				+ "; new assignment " + replacement.id(), List.of(delivery(duo, replacement)));
	}

	public Transition settle(GameState state, GameAction.SettleTask action) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		if (!isMutablePhase(state.phase())) return Transition.rejected(state, "Tasks can be settled only while ACTIVE or PAUSED");
		Duo duo = state.duos().get(action.duoId());
		if (duo == null) return Transition.rejected(state, "Duo does not exist");
		if (duo.remainingTicks() == 0) return Transition.rejected(state, "Eliminated duos cannot settle a task");
		TaskAssignment assignment = state.taskAssignmentsByDuo().get(duo.id());
		if (assignment == null || assignment.sessionNumber() != state.sessionNumber()) return Transition.rejected(state, "Duo has no current task");
		if (!assignment.id().equals(action.expectedAssignmentId())) return Transition.rejected(state, "Task changed; settlement request is stale");
		if (assignment.status() != TaskStatus.PENDING) return Transition.rejected(state, "Task is already settled");
		long revision = nextRevision(state);
		return revision < 0 ? Transition.rejected(state, "Revision cannot be incremented")
				: settleOne(state, duo, assignment, action.outcome(), revision);
	}

	/** Applies one opposing player kill to a task using eligibility from the pre-death snapshot. */
	public PvpKillUpdate applyPvpKill(GameState before, Map<UUID, Duo> duosAfterDeath,
			Map<UUID, TaskAssignment> assignmentsAfterDeath, UUID attackerDuoId) {
		Duo attackerBefore = before.duos().get(attackerDuoId);
		TaskAssignment assignment = before.taskAssignmentsByDuo().get(attackerDuoId);
		if (before.phase() != SessionPhase.ACTIVE || attackerBefore == null || attackerBefore.remainingTicks() == 0
				|| assignment == null || assignment.sessionNumber() != before.sessionNumber()
				|| assignment.status() != TaskStatus.PENDING || !(assignment.definition().trigger() instanceof TriggerSpec.PvpKill trigger)) {
			return new PvpKillUpdate(duosAfterDeath, assignmentsAfterDeath, false, null);
		}
		long progress = Math.min(TaskAssignment.MAX_PROGRESS, assignment.progress() + 1);
		boolean complete = progress >= trigger.count();
		TaskAssignment changedAssignment = new TaskAssignment(assignment.id(), assignment.duoId(), assignment.sessionNumber(),
				assignment.definition(), complete ? TaskStatus.COMPLETE : TaskStatus.PENDING, progress);
		Map<UUID, TaskAssignment> assignments = new HashMap<>(assignmentsAfterDeath);
		assignments.put(attackerDuoId, changedAssignment);
		Map<UUID, Duo> duos = new HashMap<>(duosAfterDeath);
		if (complete) {
			Duo attackerAfterDeath = duos.get(attackerDuoId);
			if (attackerAfterDeath != null && attackerAfterDeath.remainingTicks() > 0) {
				long reward = SessionSettings.secondsToTicks(assignment.definition().rewardSeconds());
				long balance = attackerAfterDeath.remainingTicks();
				long after = reward >= before.settings().maximumBalanceTicks() - balance
						? before.settings().maximumBalanceTicks() : balance + reward;
				duos.put(attackerDuoId, new Duo(attackerAfterDeath.id(), attackerAfterDeath.playerA(),
						attackerAfterDeath.playerB(), after));
			} else {
				changedAssignment = withStatus(changedAssignment, TaskStatus.VOIDED);
				assignments.put(attackerDuoId, changedAssignment);
				complete = false;
			}
		}
		return new PvpKillUpdate(Map.copyOf(duos), Map.copyOf(assignments), complete, assignment.id());
	}

	/** Settles a matching sampled biome task for either member of an eligible duo. */
	public Transition observeBiome(GameState state, GameAction.BiomeObserved action) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		if (state.phase() != SessionPhase.ACTIVE) return Transition.noChange(state, "Biome tasks are inactive outside ACTIVE");
		Duo duo = state.duos().values().stream().filter(candidate -> candidate.playerA().equals(action.playerId())
				|| candidate.playerB().equals(action.playerId())).findFirst().orElse(null);
		if (duo == null || duo.remainingTicks() == 0) return Transition.noChange(state, "Player is not eligible for a biome task");
		TaskAssignment assignment = state.taskAssignmentsByDuo().get(duo.id());
		if (assignment == null || assignment.sessionNumber() != state.sessionNumber() || assignment.status() != TaskStatus.PENDING
				|| !(assignment.definition().trigger() instanceof TriggerSpec.VisitBiome visit)
				|| !visit.biomeKeys().contains(action.biomeKey())) {
			return Transition.noChange(state, "Biome observation does not match a pending task");
		}
		long revision = nextRevision(state);
		if (revision < 0) return Transition.rejected(state, "Revision cannot be incremented");
		long before = duo.remainingTicks();
		long reward = SessionSettings.secondsToTicks(assignment.definition().rewardSeconds());
		long maximum = state.settings().maximumBalanceTicks();
		long after = reward >= maximum - before ? maximum : before + reward;
		Map<UUID, Duo> duos = new HashMap<>(state.duos());
		duos.put(duo.id(), new Duo(duo.id(), duo.playerA(), duo.playerB(), after));
		Map<UUID, TaskAssignment> assignments = new HashMap<>(state.taskAssignmentsByDuo());
		assignments.put(duo.id(), new TaskAssignment(assignment.id(), assignment.duoId(), assignment.sessionNumber(),
				assignment.definition(), TaskStatus.COMPLETE, Math.min(TaskAssignment.MAX_PROGRESS, assignment.progress() + 1)));
		GameState changed = withTasks(state, revision, state.phase(), duos, assignments);
		return Transition.accepted(changed, "Biome task completed; balance " + before + " -> " + after + " ticks");
	}

	public record PvpKillUpdate(Map<UUID, Duo> duos, Map<UUID, TaskAssignment> assignments,
			boolean completed, UUID assignmentId) { }

	/** Ends a session and settles every pending assignment in the same transition. */
	public Transition settleAtSessionEnd(GameState state) {
		Objects.requireNonNull(state, "state");
		Map<UUID, Duo> duos = new HashMap<>(state.duos());
		Map<UUID, TaskAssignment> assignments = new HashMap<>(state.taskAssignmentsByDuo());
		int failed = 0;
		int voided = 0;
		for (TaskAssignment assignment : state.taskAssignmentsByDuo().values()) {
			if (assignment.sessionNumber() != state.sessionNumber() || assignment.status() != TaskStatus.PENDING) continue;
			Duo duo = duos.get(assignment.duoId());
			if (duo == null || duo.remainingTicks() == 0) {
				assignments.put(assignment.duoId(), withStatus(assignment, TaskStatus.VOIDED));
				voided++;
			} else {
				long penalty = SessionSettings.secondsToTicks(assignment.definition().penaltySeconds());
				long after = TimeRules.subtractTicks(duo.remainingTicks(), penalty);
				duos.put(duo.id(), new Duo(duo.id(), duo.playerA(), duo.playerB(), after));
				assignments.put(assignment.duoId(), withStatus(assignment, TaskStatus.FAILED));
				failed++;
			}
		}
		try {
			GameState ended = withTasks(state, Math.incrementExact(state.revision()), SessionPhase.ENDED, duos, assignments);
			return Transition.accepted(ended, "Session ended; tasks failed=" + failed + ", voided=" + voided);
		} catch (ArithmeticException overflow) {
			return Transition.rejected(state, "Revision cannot be incremented");
		}
	}

	public static Map<UUID, TaskAssignment> voidPendingAssignments(Map<UUID, TaskAssignment> source,
			Set<UUID> duoIds) {
		Map<UUID, TaskAssignment> assignments = new HashMap<>(source);
		for (UUID duoId : duoIds) {
			TaskAssignment assignment = assignments.get(duoId);
			if (assignment != null && assignment.status() == TaskStatus.PENDING) {
				assignments.put(duoId, withStatus(assignment, TaskStatus.VOIDED));
			}
		}
		return Map.copyOf(assignments);
	}

	public Map<UUID, TaskAssignment> assign(int sessionNumber, Iterable<Duo> duos, TaskCatalog catalog) {
		if (sessionNumber <= 0) throw new IllegalArgumentException("Session number must be positive");
		Objects.requireNonNull(duos, "duos");
		Objects.requireNonNull(catalog, "catalog");
		List<TaskDefinition> orderedDefinitions = catalog.definitions().stream()
				.sorted(Comparator.comparing(TaskDefinition::id)).toList();
		List<Duo> eligibleDuos = java.util.stream.StreamSupport.stream(duos.spliterator(), false)
				.filter(duo -> duo.remainingTicks() > 0)
				.sorted(Comparator.comparing(duo -> duo.id().toString())).toList();
		Map<UUID, TaskAssignment> assignments = new LinkedHashMap<>();
		for (Duo duo : eligibleDuos) {
			long selection = stableHash("sessioncore-task-selection-v1:" + sessionNumber + ":" + duo.id());
			TaskDefinition definition = orderedDefinitions.get((int) Long.remainderUnsigned(selection, orderedDefinitions.size()));
			UUID assignmentId = UUID.nameUUIDFromBytes(("sessioncore-task-assignment-v1:" + sessionNumber + ":"
					+ duo.id() + ":" + definition.id()).getBytes(StandardCharsets.UTF_8));
			assignments.put(duo.id(), new TaskAssignment(assignmentId, duo.id(), sessionNumber, definition,
					TaskStatus.PENDING, 0));
		}
		return Map.copyOf(assignments);
	}

	private Transition settleOne(GameState state, Duo duo, TaskAssignment assignment, TaskOutcome outcome, long revision) {
		long before = duo.remainingTicks();
		long after = before;
		TaskStatus status;
		if (outcome == TaskOutcome.COMPLETE) {
			long reward = SessionSettings.secondsToTicks(assignment.definition().rewardSeconds());
			long maximum = state.settings().maximumBalanceTicks();
			after = reward >= maximum - before ? maximum : before + reward;
			status = TaskStatus.COMPLETE;
		} else {
			long penalty = SessionSettings.secondsToTicks(assignment.definition().penaltySeconds());
			after = TimeRules.subtractTicks(before, penalty);
			status = TaskStatus.FAILED;
		}
		Map<UUID, Duo> duos = new HashMap<>(state.duos());
		duos.put(duo.id(), new Duo(duo.id(), duo.playerA(), duo.playerB(), after));
		Map<UUID, TaskAssignment> assignments = new HashMap<>(state.taskAssignmentsByDuo());
		assignments.put(duo.id(), withStatus(assignment, status));
		GameState changed = withTasks(state, revision, state.phase(), duos, assignments);
		long delta = after - before;
		LifeTier tierBefore = LifeTierRules.derive(before, state.settings());
		LifeTier tierAfter = LifeTierRules.derive(after, state.settings());
		String result = outcome == TaskOutcome.COMPLETE ? "completed" : "failed";
		return Transition.accepted(changed, "Task " + result + "; balance " + before + " -> " + after
				+ " ticks (delta " + delta + "); tier " + tierBefore + " -> " + tierAfter);
	}

	private static TaskDefinition select(TaskCatalog catalog, String seed) {
		List<TaskDefinition> definitions = catalog.definitions().stream().sorted(Comparator.comparing(TaskDefinition::id)).toList();
		long selection = stableHash("sessioncore-task-assign-v1:" + seed);
		return definitions.get((int) Long.remainderUnsigned(selection, definitions.size()));
	}

	private static TaskAssignment withStatus(TaskAssignment assignment, TaskStatus status) {
		return new TaskAssignment(assignment.id(), assignment.duoId(), assignment.sessionNumber(),
				assignment.definition(), status, assignment.progress());
	}

	private static PlannedEffect.DeliverTaskAssignment delivery(Duo duo, TaskAssignment assignment) {
		return new PlannedEffect.DeliverTaskAssignment(assignment.id(), duo.id(), duo.playerA(), duo.playerB());
	}

	private static boolean isCurrentPending(TaskAssignment assignment, GameState state) {
		return assignment != null && assignment.sessionNumber() == state.sessionNumber() && assignment.status() == TaskStatus.PENDING;
	}

	private static boolean assignmentIdInUse(GameState state, UUID id) {
		return state.taskAssignmentsByDuo().values().stream().anyMatch(assignment -> assignment.id().equals(id));
	}

	private static boolean isMutablePhase(SessionPhase phase) {
		return phase == SessionPhase.ACTIVE || phase == SessionPhase.PAUSED;
	}

	private static long nextRevision(GameState state) {
		try {
			return Math.incrementExact(state.revision());
		} catch (ArithmeticException overflow) {
			return -1;
		}
	}

	private static GameState withTasks(GameState state, long revision, SessionPhase phase, Map<UUID, Duo> duos,
			Map<UUID, TaskAssignment> assignments) {
		EligibilityRules.Snapshot eligibility = EligibilityRules.reconcile(state, phase, duos, assignments);
		return new GameState(revision, phase, state.sessionNumber(), state.settings(), eligibility.duos(), eligibility.assignments(),
				state.noticesByPlayer(), state.pendingPartnerDeaths(), eligibility.role());
	}

	private static long stableHash(String input) {
		UUID hash = UUID.nameUUIDFromBytes(input.getBytes(StandardCharsets.UTF_8));
		return hash.getMostSignificantBits() ^ hash.getLeastSignificantBits();
	}
}
