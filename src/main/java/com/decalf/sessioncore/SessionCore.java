package com.decalf.sessioncore;

import com.decalf.sessioncore.fabric.FabricHooks;
import net.fabricmc.api.ModInitializer;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class SessionCore implements ModInitializer {
	public static final String MOD_ID = "sessioncore";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		FabricHooks.register();
		LOGGER.info("SessionCore server hooks registered");
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
