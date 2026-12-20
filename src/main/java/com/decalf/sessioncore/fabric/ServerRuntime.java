package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.SessionCore;
import com.decalf.sessioncore.application.EffectSink;
import com.decalf.sessioncore.application.CheckpointCoordinator;
import com.decalf.sessioncore.application.GameService;
import com.decalf.sessioncore.application.GameServiceBootstrap;
import com.decalf.sessioncore.audit.JsonlAuditSink;
import com.decalf.sessioncore.configuration.ConfigLoadException;
import com.decalf.sessioncore.configuration.ConfigLoader;
import com.decalf.sessioncore.configuration.ConfigSnapshot;
import com.decalf.sessioncore.domain.GameEngine;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.persistence.JsonStateStore;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Path;
import java.util.Objects;

public final class ServerRuntime implements AutoCloseable {
	private final MinecraftServer server;
	private final Path worldRoot;
	private final Path configDirectory;
	private ConfigSnapshot configSnapshot;
	private GameService gameService;
	private CheckpointCoordinator checkpoints;
	private String startupDiagnostic;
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

		try {
			configSnapshot = new ConfigLoader(configDirectory).load();
		} catch (ConfigLoadException invalidConfig) {
			startupDiagnostic = "Invalid configuration: " + invalidConfig.getMessage();
			started = true;
			SessionCore.LOGGER.error("SessionCore gameplay is blocked: {}", startupDiagnostic);
			return;
		}
		JsonStateStore store = new JsonStateStore(worldRoot);
		GameServiceBootstrap.Result startup = GameServiceBootstrap.start(store, configSnapshot.gameplay(),
				EffectSink.noop(), new JsonlAuditSink(worldRoot), server::isSameThread);
		if (startup instanceof GameServiceBootstrap.Ready ready) {
			gameService = ready.service();
			checkpoints = new CheckpointCoordinator(gameService, configSnapshot.storage().checkpointSeconds(), System.nanoTime());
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
		if (checkpoints == null) return;
		GameService.CheckpointResult result = checkpoints.onTick(System.nanoTime());
		if (result.faulted()) SessionCore.LOGGER.error("SessionCore checkpoint failed: {}", result.message());
	}

	public MinecraftServer server() {
		return server;
	}

	@Override
	public void close() {
		if (!started) {
			return;
		}

		started = false;
		if (checkpoints != null) {
			GameService.CheckpointResult result = checkpoints.shutdown();
			if (result.faulted()) SessionCore.LOGGER.error("SessionCore shutdown save failed: {}", result.message());
		}
		configSnapshot = null;
		gameService = null;
		checkpoints = null;
		startupDiagnostic = null;
		SessionCore.LOGGER.info("Server runtime stopped (world={})", worldRoot);
	}
}
