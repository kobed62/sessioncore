package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.SessionCore;
import com.decalf.sessioncore.application.GameService;
import com.decalf.sessioncore.presentation.PlayerViewProjection;
import com.decalf.sessioncore.presentation.PrivateHudText;
import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Server-thread ActionBar reconciler. It stores only the last text sent to each online player. */
final class HudController {
	private static final int REFRESH_TICKS = 20;
	private final Map<UUID, SentLine> sentText = new HashMap<>();
	private int ticksUntilRefresh;
	private final OwnedTierTeams tierTeams = new OwnedTierTeams();

	void initialize(MinecraftServer server, boolean teamsEnabled) {
		tierTeams.initialize(server.getScoreboard(), teamsEnabled);
	}

	void tick(MinecraftServer server, GameService service) {
		boolean periodic = --ticksUntilRefresh <= 0;
		if (periodic) ticksUntilRefresh = REFRESH_TICKS;
		reconcile(server, service, periodic);
	}

	void reconcile(MinecraftServer server, GameService service, boolean force) {
		Set<UUID> connected = new HashSet<>();
		tierTeams.reconcile(server, service.state());
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			UUID id = player.getUUID();
			connected.add(id);
			PlayerViewProjection.PrivatePlayerView view = PlayerViewProjection.privateView(
					service.state(), id, service.fault() != GameService.RuntimeFault.NONE);
			String desired = PrivateHudText.format(view);
			ChatFormatting color = view.faulted() ? ChatFormatting.RED
					: view.tier().map(HudController::colorFor).orElse(ChatFormatting.GRAY);
			SentLine line = new SentLine(desired, color);
			if (force || !line.equals(sentText.get(id))) {
				try {
					player.sendOverlayMessage(Component.literal(desired).withStyle(color));
					sentText.put(id, line);
				} catch (RuntimeException failure) {
					SessionCore.LOGGER.warn("Could not update private HUD for player {}", id, failure);
				}
			}
		}
		sentText.keySet().removeIf(id -> !connected.contains(id));
	}

	private static ChatFormatting colorFor(com.decalf.sessioncore.domain.LifeTier tier) {
		return switch (tier) {
			case GREEN -> ChatFormatting.GREEN;
			case YELLOW -> ChatFormatting.YELLOW;
			case RED -> ChatFormatting.RED;
			case ELIMINATED -> ChatFormatting.DARK_GRAY;
		};
	}

	void clearPlayer(ServerPlayer player) {
		try {
			player.sendOverlayMessage(Component.empty());
		} catch (RuntimeException failure) {
			SessionCore.LOGGER.warn("Could not clear private HUD for player {}", player.getUUID(), failure);
		} finally {
			sentText.remove(player.getUUID());
		}
	}

	void remove(UUID playerId) {
		sentText.remove(playerId);
	}

	void clearAll(MinecraftServer server) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) clearPlayer(player);
		sentText.clear();
	}

	private record SentLine(String text, ChatFormatting color) { }
}
