package com.decalf.sessioncore.client;

import com.decalf.sessioncore.client.animation.AnimationManager;
import com.decalf.sessioncore.client.animation.TotemActivationParticles;
import com.decalf.sessioncore.client.audio.PresentationSoundPlayer;
import com.decalf.sessioncore.client.network.ClientPresentationReceiver;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

	/** Client presentation composition root. */
public final class SessionCoreClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		PresentationSoundPlayer sounds = new PresentationSoundPlayer();
		AnimationManager animations = new AnimationManager(sounds);
		TotemActivationParticles totemParticles = new TotemActivationParticles();
		ClientPresentationReceiver.register(animations, sounds);
		ClientTickEvents.END_CLIENT_TICK.register(tickClient -> {
			animations.tickClientLifecycle(tickClient);
			totemParticles.tick(tickClient, animations.snapshot(), animations.drawingAllowed(tickClient));
		});
	}
}
