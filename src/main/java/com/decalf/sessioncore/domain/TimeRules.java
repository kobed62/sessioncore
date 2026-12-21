package com.decalf.sessioncore.domain;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import com.decalf.sessioncore.domain.task.TaskRules;

public final class TimeRules {
	public Transition adjust(GameState state, GameAction.AdjustTime action) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		long requestedTicks;
		try {
			requestedTicks = SessionSettings.secondsToTicks(action.seconds());
		} catch (IllegalArgumentException | ArithmeticException invalid) {
			return Transition.rejected(state, "Seconds must be nonnegative and fit in the supported tick range");
		}
		Duo target = state.duos().values().stream()
				.filter(duo -> duo.playerA().equals(action.playerId()) || duo.playerB().equals(action.playerId()))
				.findFirst().orElse(null);
		if (target == null) return Transition.rejected(state, "Player does not belong to a duo");
		long maximum = state.settings().maximumBalanceTicks();
		if (action.operation() == GameAction.TimeOperation.SET && requestedTicks > maximum) {
			return Transition.rejected(state, "Set balance cannot exceed the configured maximum");
		}
		long beforeTicks = target.remainingTicks();
		long afterTicks = switch (action.operation()) {
			case ADD -> requestedTicks >= maximum - beforeTicks ? maximum : beforeTicks + requestedTicks;
			case SUBTRACT -> subtractTicks(beforeTicks, requestedTicks);
			case SET -> requestedTicks;
		};
		if (afterTicks == beforeTicks) return Transition.noChange(state, "Duo balance is unchanged");

		long revision;
		try {
			revision = Math.incrementExact(state.revision());
		} catch (ArithmeticException overflow) {
			return Transition.rejected(state, "Revision cannot be incremented");
		}
		Map<UUID, Duo> duos = new HashMap<>(state.duos());
		duos.put(target.id(), new Duo(target.id(), target.playerA(), target.playerB(), afterTicks));
		Map<UUID, com.decalf.sessioncore.domain.task.TaskAssignment> assignments = afterTicks == 0
				? TaskRules.voidPendingAssignments(state.taskAssignmentsByDuo(), java.util.Set.of(target.id()))
				: state.taskAssignmentsByDuo();
		GameState adjusted = new GameState(revision, state.phase(), state.sessionNumber(), state.settings(), duos,
				assignments, state.noticesByPlayer(), state.pendingPartnerDeaths());
		LifeTier beforeTier = LifeTierRules.derive(beforeTicks, state.settings());
		LifeTier afterTier = LifeTierRules.derive(afterTicks, state.settings());
		String message = "Duo balance " + beforeTicks + " -> " + afterTicks + " ticks; tier " + beforeTier + " -> " + afterTier;
		return Transition.accepted(adjusted, message);
	}

	/** Applies a nonnegative penalty using the same zero clamp as producer subtraction. */
	public static long subtractTicks(long currentTicks, long penaltyTicks) {
		if (currentTicks < 0 || penaltyTicks < 0) {
			throw new IllegalArgumentException("Current time and penalty must be nonnegative");
		}
		return penaltyTicks >= currentTicks ? 0 : currentTicks - penaltyTicks;
	}
}
