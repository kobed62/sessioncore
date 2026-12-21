package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.SessionCore;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.LifeTier;
import com.decalf.sessioncore.presentation.PlayerViewProjection;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.TeamColor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Projects tier into teams whose SessionCore marker proves ownership across restarts. */
final class OwnedTierTeams {
	private static final Map<LifeTier, String> NAMES = Map.of(
			LifeTier.GREEN, "sc_green",
			LifeTier.YELLOW, "sc_yellow",
			LifeTier.RED, "sc_red",
			LifeTier.ELIMINATED, "sc_dead");
	private static final String OWNER_PREFIX = "SessionCore tier: ";
	private final Map<LifeTier, PlayerTeam> owned = new EnumMap<>(LifeTier.class);
	private final Set<String> warnedNames = new HashSet<>();
	private Scoreboard scoreboard;

	void initialize(Scoreboard target, boolean enabled) {
		scoreboard = target;
		for (LifeTier tier : LifeTier.values()) {
			String name = NAMES.get(tier);
			PlayerTeam existing = scoreboard.getPlayerTeam(name);
			if (existing != null && isOwned(existing, tier)) owned.put(tier, existing);
			else if (existing != null) warnCollision(name);
		}
		configure(enabled);
	}

	void configure(boolean enabled) {
		if (scoreboard == null) return;
		if (enabled) {
			for (LifeTier tier : LifeTier.values()) {
				if (owned.containsKey(tier)) continue;
				String name = NAMES.get(tier);
				if (scoreboard.getPlayerTeam(name) != null) continue;
				PlayerTeam created = scoreboard.addPlayerTeam(name);
				markOwned(created, tier);
				owned.put(tier, created);
			}
		} else {
			clearOwnedTeams();
		}
	}

	void reconcile(MinecraftServer server, GameState state) {
		if (scoreboard == null || owned.isEmpty()) return;
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			UUID id = player.getUUID();
			String holder = player.getScoreboardName();
			PlayerTeam desired = PlayerViewProjection.publicView(state, id)
					.map(view -> owned.get(view.tier())).orElse(null);
			PlayerTeam current = scoreboard.getPlayersTeam(holder);
			if (current == desired) continue;
			if (current != null) {
				PlayerTeam currentOwned = owned.get(tierFor(current));
				if (currentOwned != current) {
					if (desired != null) warnForeignMembership(holder, current.getName());
					continue;
				}
				scoreboard.removePlayerFromTeam(holder, current);
			}
			if (desired != null && scoreboard.getPlayersTeam(holder) == null) {
				scoreboard.addPlayerToTeam(holder, desired);
			}
		}
	}

	void clearOwnedTeams() {
		if (scoreboard == null) return;
		for (PlayerTeam team : owned.values()) {
			if (scoreboard.getPlayerTeam(team.getName()) == team) scoreboard.removePlayerTeam(team);
		}
		owned.clear();
	}

	private LifeTier tierFor(PlayerTeam team) {
		for (Map.Entry<LifeTier, PlayerTeam> entry : owned.entrySet()) {
			if (entry.getValue() == team) return entry.getKey();
		}
		return null;
	}

	private static boolean isOwned(PlayerTeam team, LifeTier tier) {
		return team.getDisplayName().getString().equals(OWNER_PREFIX + tier.name())
				&& team.getColor().orElse(null) == colorFor(tier);
	}

	private static void markOwned(PlayerTeam team, LifeTier tier) {
		team.setDisplayName(Component.literal(OWNER_PREFIX + tier.name()));
		team.setColor(java.util.Optional.of(colorFor(tier)));
	}

	private static TeamColor colorFor(LifeTier tier) {
		return switch (tier) {
			case GREEN -> TeamColor.GREEN;
			case YELLOW -> TeamColor.YELLOW;
			case RED -> TeamColor.RED;
			case ELIMINATED -> TeamColor.DARK_GRAY;
		};
	}

	private void warnCollision(String name) {
		if (warnedNames.add(name)) SessionCore.LOGGER.warn(
				"Scoreboard team {} exists without the SessionCore ownership marker; leaving it untouched", name);
	}

	private void warnForeignMembership(String holder, String teamName) {
		String key = holder + ":" + teamName;
		if (warnedNames.add(key)) SessionCore.LOGGER.warn(
				"Player {} belongs to foreign scoreboard team {}; SessionCore will not move them", holder, teamName);
	}
}
