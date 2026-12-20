package com.decalf.sessioncore.fabric;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Runtime-only UUID presence snapshot; it never retains Minecraft player instances. */
final class OnlinePlayerPresence {
	private final Set<UUID> onlinePlayers = new HashSet<>();

	void initialize(Collection<UUID> players) {
		reconcile(players);
	}

	void playerJoined(UUID playerId) {
		onlinePlayers.add(playerId);
	}

	void playerDisconnected(UUID playerId) {
		onlinePlayers.remove(playerId);
	}

	void reconcile(Collection<UUID> players) {
		onlinePlayers.clear();
		onlinePlayers.addAll(players);
	}

	Set<UUID> snapshot() {
		return Set.copyOf(onlinePlayers);
	}
}
