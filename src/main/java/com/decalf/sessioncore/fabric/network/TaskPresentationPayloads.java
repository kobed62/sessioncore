package com.decalf.sessioncore.fabric.network;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;

/** Shared registration invoked from the common entrypoint on every modded physical side. */
public final class TaskPresentationPayloads {
	private static boolean registered;

	private TaskPresentationPayloads() { }

	public static void registerCommon() {
		if (registered) return;
		PayloadTypeRegistry.clientboundPlay().register(TaskPresentationPayloadV1.TYPE,
				TaskPresentationPayloadV1.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(PresentationSoundPayloadV1.TYPE,
				PresentationSoundPayloadV1.CODEC);
		registered = true;
	}
}
