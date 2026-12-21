package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.SessionCore;
import com.decalf.sessioncore.application.GameService;
import com.decalf.sessioncore.configuration.HudMode;
import com.decalf.sessioncore.configuration.PresentationSettings;
import com.decalf.sessioncore.presentation.PlayerViewProjection;
import com.decalf.sessioncore.presentation.PrivateHudText;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Server-thread private HUD reconciler for ActionBar and per-player Boss Bar modes. */
final class HudController {
	private static final int REFRESH_TICKS = 20;
	private final Map<UUID, SentLine> sentText = new HashMap<>();
	private int ticksUntilRefresh;
	private final OwnedTierTeams tierTeams = new OwnedTierTeams();
	private final Map<UUID, ServerBossEvent> privateBars = new HashMap<>();
	private final Map<UUID, Float> privateBarProgress = new HashMap<>();
	private HudMode mode = HudMode.ACTION_BAR;

	void initialize(MinecraftServer server, PresentationSettings settings) {
		tierTeams.initialize(server.getScoreboard(), settings.useScoreboardTeams());
		mode = settings.hud();
	}

	void configure(MinecraftServer server, PresentationSettings settings) {
		if (mode != settings.hud()) {
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				removePrivateBar(player.getUUID());
				player.sendOverlayMessage(Component.empty());
			}
			sentText.clear();
			mode = settings.hud();
		}
		tierTeams.configure(settings.useScoreboardTeams());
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
			ChatFormatting color = view.faulted() ? ChatFormatting.RED
					: view.tier().map(HudController::colorFor).orElse(ChatFormatting.GRAY);
			if (mode == HudMode.PRIVATE_BOSS_BAR) {
				if (view.remainingTicks().isEmpty() || (view.phase() != com.decalf.sessioncore.domain.SessionPhase.ACTIVE
						&& view.phase() != com.decalf.sessioncore.domain.SessionPhase.PAUSED)) {
					removePrivateBar(id);
					continue;
				}
				String desired = PrivateHudText.format(view);
				BossEvent.BossBarColor bossColor = view.faulted() ? BossEvent.BossBarColor.RED
						: bossColorFor(view.tier().orElseThrow());
				ServerBossEvent bar = privateBars.get(id);
				if (bar == null) {
					bar = new ServerBossEvent(UUID.randomUUID(), Component.literal(desired), bossColor,
							BossEvent.BossBarOverlay.PROGRESS);
					bar.addPlayer(player);
					privateBars.put(id, bar);
				}
				SentLine line = new SentLine(desired, color);
				if (force || !line.equals(sentText.get(id))) {
					bar.setName(Component.literal(desired).withStyle(color));
					bar.setColor(bossColor);
					bar.setVisible(true);
					sentText.put(id, line);
				}
				float progress = Math.max(0.0F, Math.min(1.0F,
						(float) view.remainingTicks().getAsLong() / service.state().settings().maximumBalanceTicks()));
				Float previousProgress = privateBarProgress.get(id);
				if (force || previousProgress == null || Float.compare(previousProgress, progress) != 0) {
					bar.setProgress(progress);
					privateBarProgress.put(id, progress);
				}
				continue;
			}
			removePrivateBar(id);
			String desired = PrivateHudText.format(view);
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
		for (UUID id : Set.copyOf(privateBars.keySet())) if (!connected.contains(id)) removePrivateBar(id);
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
		removePrivateBar(playerId);
	}

	void clearAll(MinecraftServer server) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			clearPlayer(player);
			removePrivateBar(player.getUUID());
		}
		sentText.clear();
		privateBars.values().forEach(ServerBossEvent::removeAllPlayers);
		privateBars.clear();
		privateBarProgress.clear();
	}

	private void removePrivateBar(UUID playerId) {
		ServerBossEvent bar = privateBars.remove(playerId);
		if (bar != null) bar.removeAllPlayers();
		privateBarProgress.remove(playerId);
		sentText.remove(playerId);
	}

	private static BossEvent.BossBarColor bossColorFor(com.decalf.sessioncore.domain.LifeTier tier) {
		return switch (tier) {
			case GREEN -> BossEvent.BossBarColor.GREEN;
			case YELLOW -> BossEvent.BossBarColor.YELLOW;
			case RED -> BossEvent.BossBarColor.RED;
			case ELIMINATED -> BossEvent.BossBarColor.WHITE;
		};
	}

	private record SentLine(String text, ChatFormatting color) { }
}
