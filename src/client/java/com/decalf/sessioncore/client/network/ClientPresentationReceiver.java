package com.decalf.sessioncore.client.network;

import com.decalf.sessioncore.client.animation.AnimationManager;
import com.decalf.sessioncore.client.audio.PresentationSoundPlayer;
import com.decalf.sessioncore.fabric.network.PresentationSoundPayloadV1;
import com.decalf.sessioncore.fabric.network.TaskPresentationPayloadV1;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public final class ClientPresentationReceiver {
	private static final AtomicLong GENERATIONS = new AtomicLong();
	private static final AtomicReference<ClientPacketListener> CURRENT = new AtomicReference<>();
	private ClientPresentationReceiver() { }

	public static void register(AnimationManager manager, PresentationSoundPlayer sounds) {
		ClientPlayNetworking.registerGlobalReceiver(TaskPresentationPayloadV1.TYPE, (payload, context) -> {
			long generation = GENERATIONS.get();
			Minecraft client = context.client();
			ClientPacketListener connection = CURRENT.get();
			if (connection == null || connection != context.player().connection) return;
			boolean ready = AnimationManager.readyToStart(client);
			manager.receive(payload, generation, System.nanoTime(), ready);
		});
		ClientPlayNetworking.registerGlobalReceiver(PresentationSoundPayloadV1.TYPE, (payload, context) -> {
			long generation = GENERATIONS.get();
			ClientPacketListener connection = CURRENT.get();
			if (connection == null || connection != context.player().connection) return;
			sounds.receive(payload, generation);
		});
		ClientPlayConnectionEvents.INIT.register((handler, client) -> {
			long generation = GENERATIONS.incrementAndGet();
			CURRENT.set(handler);
			manager.newConnection(generation);
			sounds.newConnection(generation);
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			if (CURRENT.compareAndSet(handler, null)) {
				long generation = GENERATIONS.get();
				manager.disconnect(generation);
				sounds.disconnect(generation);
			}
		});
	}
}
