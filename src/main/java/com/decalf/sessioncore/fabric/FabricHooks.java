package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.SessionCore;
import com.decalf.sessioncore.configuration.ConfigLoadException;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.server.MinecraftServer;

public final class FabricHooks {
	private ServerRuntime runtime;

	private FabricHooks() {
	}

	public static void register() {
		FabricHooks hooks = new FabricHooks();
		ServerLifecycleEvents.SERVER_STARTED.register(hooks::startServer);
		ServerLifecycleEvents.SERVER_STOPPING.register(hooks::stopServer);
		ServerTickEvents.END_SERVER_TICK.register(hooks::tickServer);
		CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) ->
				new ProducerCommands(() -> hooks.runtime).register(dispatcher));
	}

	private void startServer(MinecraftServer server) {
		if (runtime != null) {
			if (runtime.owns(server)) {
				SessionCore.LOGGER.warn("Ignoring duplicate server start callback");
				return;
			}

			stopServer(runtime.server());
		}

		ServerRuntime startingRuntime = new ServerRuntime(server);
		try {
			startingRuntime.start();
			runtime = startingRuntime;
		} catch (ConfigLoadException invalidConfig) {
			startingRuntime.close();
			SessionCore.LOGGER.error("SessionCore runtime was not started: {}", invalidConfig.getMessage());
		} catch (RuntimeException | Error failure) {
			startingRuntime.close();
			throw failure;
		}
	}

	private void stopServer(MinecraftServer server) {
		if (runtime == null || !runtime.owns(server)) {
			return;
		}

		ServerRuntime stoppingRuntime = runtime;
		runtime = null;
		stoppingRuntime.close();
	}

	private void tickServer(MinecraftServer server) {
		if (runtime != null && runtime.owns(server)) runtime.tick();
	}
}
