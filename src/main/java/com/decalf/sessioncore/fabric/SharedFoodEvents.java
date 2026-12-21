package com.decalf.sessioncore.fabric;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.server.level.ServerPlayer;

/** Platform observations for food updates that Fabric does not expose as a public event. */
public final class SharedFoodEvents {
	public static final Event<PlayerFoodEvent> AFTER_EAT = createEvent();
	public static final Event<PlayerFoodEvent> BEFORE_PLAYER_TICK = createEvent();
	public static final Event<PlayerFoodEvent> AFTER_PLAYER_TICK = createEvent();

	private SharedFoodEvents() { }

	private static Event<PlayerFoodEvent> createEvent() {
		return EventFactory.createArrayBacked(PlayerFoodEvent.class,
				listeners -> player -> {
					for (PlayerFoodEvent listener : listeners) listener.onEvent(player);
				});
	}

	@FunctionalInterface
	public interface PlayerFoodEvent {
		void onEvent(ServerPlayer player);
	}
}
