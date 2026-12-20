package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.SessionCore;
import com.decalf.sessioncore.application.EffectSink;
import com.decalf.sessioncore.application.CheckpointCoordinator;
import com.decalf.sessioncore.application.GameService;
import com.decalf.sessioncore.application.GameServiceBootstrap;
import com.decalf.sessioncore.application.GameplayTicker;
import com.decalf.sessioncore.audit.JsonlAuditSink;
import com.decalf.sessioncore.configuration.ConfigLoadException;
import com.decalf.sessioncore.configuration.ConfigLoader;
import com.decalf.sessioncore.configuration.ConfigSnapshot;
import com.decalf.sessioncore.persistence.JsonStateStore;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Path;
import java.util.Set;
import java.util.Objects;
import java.util.UUID;

public final class ServerRuntime implements AutoCloseable {
	private final MinecraftServer server;
	private final Path worldRoot;
	private final Path configDirectory;
	private ConfigSnapshot configSnapshot;
	private GameService gameService;
	private CheckpointCoordinator checkpoints;
	private String startupDiagnostic;
	private final OnlinePlayerPresence onlinePlayers = new OnlinePlayerPresence();
	private final GameplayTicker gameplayTicker = new GameplayTicker();
	private final HudController hudController = new HudController();
	private boolean started;

	public ServerRuntime(MinecraftServer server) {
		this.server = Objects.requireNonNull(server, "server");
		this.worldRoot = server.getWorldPath(LevelResource.ROOT);
		this.configDirectory = FabricLoader.getInstance().getConfigDir().resolve(SessionCore.MOD_ID);
	}

	public void start() {
		if (started) {
			return;
		}
		assertServerThread();
		reconcileOnlinePlayers();

		try {
			configSnapshot = new ConfigLoader(configDirectory).load();
		} catch (ConfigLoadException invalidConfig) {
			startupDiagnostic = "Invalid configuration: " + invalidConfig.getMessage();
			started = true;
			SessionCore.LOGGER.error("SessionCore gameplay is blocked: {}", startupDiagnostic);
			return;
		}
		hudController.initialize(server, configSnapshot.presentation().useScoreboardTeams());
		JsonStateStore store = new JsonStateStore(worldRoot);
		GameServiceBootstrap.Result startup = GameServiceBootstrap.start(store, configSnapshot.gameplay(),
				EffectSink.noop(), new JsonlAuditSink(worldRoot), server::isSameThread);
		if (startup instanceof GameServiceBootstrap.Ready ready) {
			gameService = ready.service();
			checkpoints = new CheckpointCoordinator(gameService, configSnapshot.storage().checkpointSeconds(), System.nanoTime());
			warnIfEmptyServerMayPause(ready.service().state().settings().tickOfflineDuos()
					|| configSnapshot.gameplay().tickOfflineDuos());
			ready.backupRevision().ifPresent(revision -> SessionCore.LOGGER.warn(
					"Valid backup state is present at revision {}; it was not restored", revision));
		} else {
			GameServiceBootstrap.Blocked blocked = (GameServiceBootstrap.Blocked) startup;
			startupDiagnostic = blocked.backupRevision()
					.map(revision -> blocked.reason() + " (valid backup revision " + revision + ")")
					.orElse(blocked.reason());
			SessionCore.LOGGER.error("SessionCore gameplay is blocked: {}", blocked.reason());
			blocked.backupRevision().ifPresent(revision -> SessionCore.LOGGER.warn(
					"Valid backup state is available at revision {}; explicit recovery is required", revision));
		}
		started = true;
		if (gameService != null) hudController.reconcile(server, gameService, true);
		SessionCore.LOGGER.info("Server runtime started (world={}, config={})", worldRoot, configDirectory);
	}

	public ConfigSnapshot configSnapshot() {
		if (!started) {
			throw new IllegalStateException("Server runtime has not started");
		}
		return configSnapshot;
	}

	public boolean owns(MinecraftServer candidate) {
		return server == candidate;
	}

	public GameService gameService() {
		if (!started) throw new IllegalStateException("Server runtime has not started");
		if (gameService == null) throw new IllegalStateException("SessionCore gameplay is blocked: " + startupDiagnostic);
		return gameService;
	}

	public String startupDiagnostic() { return startupDiagnostic; }

	public boolean isGameplayReady() { return started && gameService != null; }

	public void tick() {
		assertServerThread();
		if (!started) return;
		reconcileOnlinePlayers();
		if (gameService != null) {
			gameplayTicker.tick(gameService, onlinePlayers.snapshot()).ifPresent(this::reportTickResult);
			hudController.tick(server, gameService);
		}
		if (checkpoints != null) {
			GameService.CheckpointResult result = checkpoints.onTick(System.nanoTime());
			if (result.faulted()) SessionCore.LOGGER.error("SessionCore checkpoint failed: {}", result.message());
		}
	}

	public void playerJoined(UUID playerId) {
		assertServerThread();
		onlinePlayers.playerJoined(Objects.requireNonNull(playerId, "playerId"));
		if (gameService != null) hudController.reconcile(server, gameService, true);
	}

	public void playerDisconnected(UUID playerId) {
		assertServerThread();
		onlinePlayers.playerDisconnected(Objects.requireNonNull(playerId, "playerId"));
		hudController.remove(playerId);
	}

	public void playerRespawned(ServerPlayer player) {
		assertServerThread();
		if (gameService != null) hudController.reconcile(server, gameService, true);
	}

	public void reconcileHud() {
		assertServerThread();
		if (gameService != null) hudController.reconcile(server, gameService, true);
	}

	Set<UUID> onlinePlayers() {
		assertServerThread();
		return onlinePlayers.snapshot();
	}

	private void reportTickResult(GameService.ActionResult result) {
		if (result.runtimeFaulted()) {
			SessionCore.LOGGER.error("SessionCore clock tick faulted: {}", result.message());
		} else if (result.warning().isPresent()) {
			SessionCore.LOGGER.warn("SessionCore clock effect/audit warning: {}", result.warning().orElseThrow());
		}
	}

	private void reconcileOnlinePlayers() {
		onlinePlayers.reconcile(server.getPlayerList().getPlayers().stream().map(ServerPlayer::getUUID).toList());
	}

	private void warnIfEmptyServerMayPause(boolean offlineTickingRequired) {
		if (offlineTickingRequired && server instanceof DedicatedServer dedicatedServer
				&& dedicatedServer.pauseWhenEmptySeconds() != -1) {
			SessionCore.LOGGER.warn(
					"tickOfflineDuos is enabled, but pause-when-empty-seconds={} may stop server ticks while empty; set it to -1 to keep offline clocks advancing",
					dedicatedServer.pauseWhenEmptySeconds()
			);
		}
	}

	private void assertServerThread() {
		if (!server.isSameThread()) throw new IllegalStateException("ServerRuntime must be accessed on the server thread");
	}

	public MinecraftServer server() {
		return server;
	}

	@Override
	public void close() {
		if (!started) {
			return;
		}
		assertServerThread();
		hudController.clearAll(server);

		started = false;
		if (checkpoints != null) {
			GameService.CheckpointResult result = checkpoints.shutdown();
			if (result.faulted()) SessionCore.LOGGER.error("SessionCore shutdown save failed: {}", result.message());
		}
		configSnapshot = null;
		gameService = null;
		checkpoints = null;
		startupDiagnostic = null;
		onlinePlayers.reconcile(Set.of());
		SessionCore.LOGGER.info("Server runtime stopped (world={})", worldRoot);
	}
}
