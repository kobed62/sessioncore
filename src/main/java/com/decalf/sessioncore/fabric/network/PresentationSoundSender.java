package com.decalf.sessioncore.fabric.network;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Sends private, sequenced sound cues to compatible connected clients. */
public final class PresentationSoundSender {
	private final MinecraftServer server;
	private final Map<UUID, Long> nextSequence = new HashMap<>();

	public PresentationSoundSender(MinecraftServer server) {
		this.server = Objects.requireNonNull(server, "server");
	}

	public boolean play(ServerPlayer player, PresentationSoundPayloadV1.Cue cue) {
		return send(player, PresentationSoundPayloadV1.Operation.PLAY, cue);
	}

	public boolean stop(ServerPlayer player, PresentationSoundPayloadV1.Cue cue) {
		return send(player, PresentationSoundPayloadV1.Operation.STOP, cue);
	}

	public void playerDisconnected(UUID playerId) {
		assertServerThread();
		nextSequence.remove(Objects.requireNonNull(playerId, "playerId"));
	}

	public void clear() {
		assertServerThread();
		nextSequence.clear();
	}

	private boolean send(ServerPlayer player, PresentationSoundPayloadV1.Operation operation,
			PresentationSoundPayloadV1.Cue cue) {
		assertServerThread();
		Objects.requireNonNull(player, "player");
		Objects.requireNonNull(cue, "cue");
		if (server.getPlayerList().getPlayer(player.getUUID()) != player
				|| !ServerPlayNetworking.canSend(player, PresentationSoundPayloadV1.TYPE)) return false;
		long sequence = nextSequence.getOrDefault(player.getUUID(), 0L) + 1L;
		nextSequence.put(player.getUUID(), sequence);
		ServerPlayNetworking.send(player, new PresentationSoundPayloadV1(operation, cue, sequence));
		return true;
	}

	private void assertServerThread() {
		if (!server.isSameThread()) throw new IllegalStateException("Presentation sound sends must run on the server thread");
	}
}
