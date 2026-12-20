package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.SessionCore;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Path;
import java.util.Objects;

public final class ServerRuntime implements AutoCloseable {
	private final MinecraftServer server;
	private final Path worldRoot;
	private final Path configDirectory;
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

		started = true;
		SessionCore.LOGGER.info("Server runtime started (world={}, config={})", worldRoot, configDirectory);
	}

	public boolean owns(MinecraftServer candidate) {
		return server == candidate;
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
		SessionCore.LOGGER.info("Server runtime stopped (world={})", worldRoot);
	}
}
