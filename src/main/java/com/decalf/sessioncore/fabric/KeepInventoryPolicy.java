package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.SessionCore;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.Objects;

/** SessionCore's explicit owner for the server-wide keepInventory gamerule. */
final class KeepInventoryPolicy {
	private final MinecraftServer server;
	private boolean repairAttempted;
	private boolean degraded;
	private String diagnostic = "not checked";

	KeepInventoryPolicy(MinecraftServer server) {
		this.server = Objects.requireNonNull(server, "server");
	}

	boolean enforce(String boundary) {
		if (!server.isSameThread()) throw new IllegalStateException("Gamerule policy must run on the server thread");
		try {
			var rules = server.getGameRules();
			if (rules.get(GameRules.KEEP_INVENTORY)) {
				degraded = false;
				diagnostic = "keepInventory=true";
				return true;
			}
			if (repairAttempted) {
				degraded = true;
				diagnostic = "keepInventory drifted after SessionCore's one automatic repair; producer repair required";
				return false;
			}
			repairAttempted = true;
			rules.set(GameRules.KEEP_INVENTORY, true, server);
			if (rules.get(GameRules.KEEP_INVENTORY)) {
				degraded = false;
				diagnostic = "keepInventory drift repaired at " + boundary;
				SessionCore.LOGGER.warn("SessionCore restored the server-wide keepInventory rule at {}", boundary);
				return true;
			}
			degraded = true;
			diagnostic = "keepInventory could not be enabled at " + boundary + "; producer repair required";
			SessionCore.LOGGER.error("SessionCore could not enable the server-wide keepInventory rule at {}", boundary);
			return false;
		} catch (RuntimeException failure) {
			degraded = true;
			diagnostic = "keepInventory policy failed at " + boundary + " (" + failure.getClass().getSimpleName() + ")";
			SessionCore.LOGGER.error("SessionCore keepInventory policy failed at {}", boundary, failure);
			return false;
		}
	}

	boolean degraded() { return degraded; }
	String diagnostic() { return diagnostic; }
}
