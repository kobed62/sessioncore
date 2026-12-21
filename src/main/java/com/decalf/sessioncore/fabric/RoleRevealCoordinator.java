package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.domain.RoleAssignment;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundClearTitlesPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Delivers private two-stage role reveals only after an explicit producer command. */
final class RoleRevealCoordinator {
	private static final int REVEAL_DELAY_TICKS = 30;
	private final MinecraftServer server;
	private final Map<UUID, PendingReveal> pending = new HashMap<>();

	RoleRevealCoordinator(MinecraftServer server) { this.server = Objects.requireNonNull(server, "server"); }

	void begin(RoleAssignment assignment, long currentTick) {
		if (!server.isSameThread()) throw new IllegalStateException("Role reveal must run on the server thread");
		for (UUID playerId : assignment.participantIds()) {
			ServerPlayer player = server.getPlayerList().getPlayer(playerId);
			if (player == null) continue;
			String role = assignment.roleFor(playerId);
			String codeword = assignment.societyMemberIds().contains(playerId) ? assignment.societyCodeword() : null;
			pending.put(playerId, new PendingReveal(player.connection, currentTick + REVEAL_DELAY_TICKS, role, codeword));
			player.connection.send(new ClientboundSetTitlesAnimationPacket(10, REVEAL_DELAY_TICKS, 10));
			player.connection.send(new ClientboundClearTitlesPacket(true));
			player.connection.send(new ClientboundSetTitleTextPacket(Component.literal("You are ...").withStyle(ChatFormatting.RED)));
		}
	}

	void tick(long currentTick) {
		if (!server.isSameThread()) throw new IllegalStateException("Role reveal must run on the server thread");
		for (Map.Entry<UUID, PendingReveal> entry : Map.copyOf(pending).entrySet()) {
			PendingReveal reveal = entry.getValue();
			if (currentTick < reveal.revealAtTick()) continue;
			pending.remove(entry.getKey());
			ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
			if (player == null || player.connection != reveal.connection()) continue;
			player.connection.send(new ClientboundSetTitleTextPacket(Component.literal(reveal.role()).withStyle(ChatFormatting.RED)));
			if (reveal.codeword() != null) player.connection.send(new ClientboundSetSubtitleTextPacket(
					Component.literal("Codeword: " + reveal.codeword()).withStyle(ChatFormatting.GOLD)));
		}
	}

	void cancel(RoleAssignment assignment) {
		if (!server.isSameThread()) throw new IllegalStateException("Role reveal cancellation must run on the server thread");
		for (UUID playerId : assignment.participantIds()) {
			PendingReveal reveal = pending.remove(playerId);
			ServerPlayer player = server.getPlayerList().getPlayer(playerId);
			if (reveal != null && player != null && player.connection == reveal.connection())
				player.connection.send(new ClientboundClearTitlesPacket(false));
		}
	}

	void playerDisconnected(UUID playerId) { pending.remove(playerId); }
	void clear() { pending.clear(); }

	private record PendingReveal(ServerGamePacketListenerImpl connection, long revealAtTick, String role, String codeword) { }
}
