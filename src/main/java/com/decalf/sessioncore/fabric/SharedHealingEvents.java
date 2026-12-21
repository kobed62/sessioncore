package com.decalf.sessioncore.fabric;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.server.level.ServerPlayer;

/** Platform observation for healing paths that Fabric does not expose as a public event. */
public final class SharedHealingEvents {
	public static final Event<AfterHeal> AFTER_HEAL = EventFactory.createArrayBacked(AfterHeal.class,
			listeners -> (player, healthBefore, healthAfter, natural) -> {
				for (AfterHeal listener : listeners) {
					listener.afterHeal(player, healthBefore, healthAfter, natural);
				}
			});

	private SharedHealingEvents() { }

	@FunctionalInterface
	public interface AfterHeal {
		void afterHeal(ServerPlayer player, float healthBefore, float healthAfter, boolean natural);
	}
}
