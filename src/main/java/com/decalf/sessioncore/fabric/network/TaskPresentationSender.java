package com.decalf.sessioncore.fabric.network;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

	/** Recipient-only, capability-gated transport. */
public final class TaskPresentationSender {
	private final MinecraftServer server;
	private final Map<UUID, ConnectionSequence> sequences = new HashMap<>();

	public TaskPresentationSender(MinecraftServer server) {
		this.server = Objects.requireNonNull(server, "server");
	}

	public SendResult send(ServerPlayer recipient, TaskPresentationPayloadV1.Operation operation,
			UUID assignmentId) {
		assertServerThread();
		Objects.requireNonNull(recipient, "recipient");
		Objects.requireNonNull(operation, "operation");
		Objects.requireNonNull(assignmentId, "assignmentId");
		if (server.getPlayerList().getPlayer(recipient.getUUID()) != recipient
				|| !recipient.connection.isAcceptingMessages()) return SendResult.NOT_CONNECTED;

		ServerGamePacketListenerImpl connection = recipient.connection;
		ConnectionSequence current = sequences.get(recipient.getUUID());
		if (current == null || current.connection() != connection) current = new ConnectionSequence(connection, 1);
		if (current.nextSequence() == Long.MAX_VALUE) return SendResult.SEQUENCE_EXHAUSTED;

		long sequence = current.nextSequence();
		sequences.put(recipient.getUUID(), new ConnectionSequence(connection, sequence + 1));
		TaskPresentationPayloadV1 payload = new TaskPresentationPayloadV1(operation, assignmentId, sequence);
		if (!ServerPlayNetworking.canSend(recipient, TaskPresentationPayloadV1.TYPE)) return SendResult.UNSUPPORTED;
		try {
			ServerPlayNetworking.send(recipient, payload);
			return SendResult.HANDED_OFF;
		} catch (RuntimeException failure) {
			return SendResult.SEND_FAILED;
		}
	}

	public boolean supports(ServerPlayer recipient) {
		assertServerThread();
		return server.getPlayerList().getPlayer(recipient.getUUID()) == recipient
				&& recipient.connection.isAcceptingMessages()
				&& ServerPlayNetworking.canSend(recipient, TaskPresentationPayloadV1.TYPE);
	}

	public void playerDisconnected(UUID playerId) {
		assertServerThread();
		sequences.remove(Objects.requireNonNull(playerId, "playerId"));
	}

	public void clear() {
		assertServerThread();
		sequences.clear();
	}

	private void assertServerThread() {
		if (!server.isSameThread()) throw new IllegalStateException("Task presentation sends must run on the server thread");
	}

	private record ConnectionSequence(ServerGamePacketListenerImpl connection, long nextSequence) { }

	public enum SendResult {
		HANDED_OFF,
		UNSUPPORTED,
		NOT_CONNECTED,
		SEQUENCE_EXHAUSTED,
		SEND_FAILED
	}
}
