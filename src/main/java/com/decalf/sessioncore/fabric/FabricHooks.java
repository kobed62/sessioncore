package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.SessionCore;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;

public final class FabricHooks {
	private ServerRuntime runtime;

	private FabricHooks() {
	}

	public static void register() {
		FabricHooks hooks = new FabricHooks();
		ServerLifecycleEvents.SERVER_STARTED.register(hooks::startServer);
		ServerLifecycleEvents.SERVER_STOPPING.register(hooks::stopServer);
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
}
