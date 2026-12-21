package com.decalf.sessioncore;

import com.decalf.sessioncore.fabric.FabricHooks;
import net.fabricmc.api.DedicatedServerModInitializer;

/** Dedicated-server-only bootstrap for gameplay hooks and world policy. */
public final class SessionCoreServer implements DedicatedServerModInitializer {
	@Override
	public void onInitializeServer() {
		FabricHooks.register();
		SessionCore.LOGGER.info("SessionCore dedicated-server hooks registered");
	}
}
