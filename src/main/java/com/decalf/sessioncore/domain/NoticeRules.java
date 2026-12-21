package com.decalf.sessioncore.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Bounded private notice backlog operations. */
public final class NoticeRules {
	public Map<UUID, List<Notice>> appendDeathNotices(GameState state, GameAction.PlayerDied action,
			Duo duo, long balanceBefore, long balanceAfter) {
		Map<UUID, List<Notice>> notices = new HashMap<>(state.noticesByPlayer());
		for (UUID recipient : List.of(duo.playerA(), duo.playerB())) {
			Notice notice = Notice.death(action.eventId(), recipient, state.sessionNumber(), action.victimId(),
					action.cause(), balanceBefore, balanceAfter);
			notices.put(recipient, append(notices.getOrDefault(recipient, List.of()), notice,
					recipient, state.sessionNumber()));
		}
		return Map.copyOf(notices);
	}

	public Transition acknowledge(GameState state, GameAction.AcknowledgeNotices action) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		List<Notice> existing = state.noticesByPlayer().getOrDefault(action.playerId(), List.of());
		if (existing.isEmpty() || action.noticeIds().isEmpty()) return Transition.noChange(state, "No notices acknowledged");
		List<Notice> remaining = existing.stream().filter(notice -> !action.noticeIds().contains(notice.id())).toList();
		if (remaining.size() == existing.size()) return Transition.noChange(state, "No notices acknowledged");
		long revision;
		try {
			revision = Math.incrementExact(state.revision());
		} catch (ArithmeticException overflow) {
			return Transition.rejected(state, "Revision cannot be incremented");
		}
		Map<UUID, List<Notice>> updated = new HashMap<>(state.noticesByPlayer());
		if (remaining.isEmpty()) updated.remove(action.playerId());
		else updated.put(action.playerId(), remaining);
		GameState acknowledged = new GameState(revision, state.phase(), state.sessionNumber(), state.settings(),
				state.duos(), state.taskAssignmentsByDuo(), updated, state.pendingPartnerDeaths(), state.roleAssignment());
		return Transition.dirty(acknowledged, "Acknowledged " + (existing.size() - remaining.size()) + " notice(s)");
	}

	private static List<Notice> append(List<Notice> existing, Notice next, UUID recipient, int sessionNumber) {
		if (existing.stream().anyMatch(notice -> notice.id().equals(next.id()))) return existing;
		ArrayList<Notice> backlog = new ArrayList<>(existing);
		if (backlog.size() < Notice.MAX_BACKLOG_PER_PLAYER) {
			backlog.add(next);
			return List.copyOf(backlog);
		}
		int summaryIndex = indexOfSummary(backlog);
		if (summaryIndex >= 0) {
			int oldest = oldestDetailIndex(backlog);
			backlog.remove(oldest);
			summaryIndex = indexOfSummary(backlog);
			Notice summary = backlog.get(summaryIndex);
			long updatedCount = summary.omittedCount() == Long.MAX_VALUE
					? Long.MAX_VALUE : summary.omittedCount() + 1;
			backlog.set(summaryIndex, summary.withOmittedCount(updatedCount));
		} else {
			backlog.removeFirst();
			backlog.removeFirst();
			backlog.addFirst(Notice.overflow(recipient, sessionNumber, next.eventId(), 2));
		}
		backlog.add(next);
		return List.copyOf(backlog);
	}

	private static int indexOfSummary(List<Notice> backlog) {
		for (int index = 0; index < backlog.size(); index++) {
			if (backlog.get(index).kind() == Notice.Kind.OVERFLOW_SUMMARY) return index;
		}
		return -1;
	}

	private static int oldestDetailIndex(List<Notice> backlog) {
		for (int index = 0; index < backlog.size(); index++) {
			if (backlog.get(index).kind() != Notice.Kind.OVERFLOW_SUMMARY) return index;
		}
		throw new IllegalStateException("Full notice backlog has no detail notice to replace");
	}
}
