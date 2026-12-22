package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.domain.RoleAssignment;
import com.decalf.sessioncore.fabric.network.PresentationSoundPayloadV1;
import com.decalf.sessioncore.fabric.network.PresentationSoundSender;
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
	private static final int INTRO_TICKS = 40;
	private static final int COUNTDOWN_TICKS = 20;
	private final MinecraftServer server;
	private final PresentationSoundSender sounds;
	private final Map<UUID, PendingReveal> pending = new HashMap<>();

	RoleRevealCoordinator(MinecraftServer server, PresentationSoundSender sounds) {
		this.server = Objects.requireNonNull(server, "server");
		this.sounds = Objects.requireNonNull(sounds, "sounds");
	}

	void begin(RoleAssignment assignment, long currentTick) {
		if (!server.isSameThread()) throw new IllegalStateException("Role reveal must run on the server thread");
		for (UUID playerId : assignment.participantIds()) {
			ServerPlayer player = server.getPlayerList().getPlayer(playerId);
			if (player == null) continue;
			String role = assignment.roleFor(playerId);
			String codeword = assignment.societyMemberIds().contains(playerId) ? assignment.societyCodeword() : null;
			pending.put(playerId, new PendingReveal(player.connection, currentTick + INTRO_TICKS,
					Stage.COUNTDOWN_THREE, role, codeword));
			player.connection.send(new ClientboundClearTitlesPacket(true));
			player.connection.send(new ClientboundSetTitlesAnimationPacket(10, INTRO_TICKS - 10, 0));
			player.connection.send(new ClientboundSetTitleTextPacket(Component.literal("You are ...").withStyle(ChatFormatting.RED)));
			sounds.stop(player, PresentationSoundPayloadV1.Cue.ROLE_REVEAL);
			sounds.stop(player, PresentationSoundPayloadV1.Cue.ROLE_SUSPENSE);
			sounds.play(player, PresentationSoundPayloadV1.Cue.ROLE_SUSPENSE);
		}
	}

	void tick(long currentTick) {
		if (!server.isSameThread()) throw new IllegalStateException("Role reveal must run on the server thread");
		for (Map.Entry<UUID, PendingReveal> entry : Map.copyOf(pending).entrySet()) {
			PendingReveal reveal = entry.getValue();
			if (currentTick < reveal.nextAtTick()) continue;
			ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
			if (player == null || player.connection != reveal.connection()) {
				pending.remove(entry.getKey());
				continue;
			}
			switch (reveal.stage()) {
				case COUNTDOWN_THREE -> showCountdown(player, "3", ChatFormatting.GREEN,
						new PendingReveal(reveal.connection(), currentTick + COUNTDOWN_TICKS,
								Stage.COUNTDOWN_TWO, reveal.role(), reveal.codeword()));
				case COUNTDOWN_TWO -> showCountdown(player, "2", ChatFormatting.YELLOW,
						new PendingReveal(reveal.connection(), currentTick + COUNTDOWN_TICKS,
								Stage.COUNTDOWN_ONE, reveal.role(), reveal.codeword()));
				case COUNTDOWN_ONE -> showCountdown(player, "1", ChatFormatting.RED,
						new PendingReveal(reveal.connection(), currentTick + COUNTDOWN_TICKS,
								Stage.REVEAL, reveal.role(), reveal.codeword()));
				case REVEAL -> showRole(player, reveal);
			}
		}
	}

	void cancel(RoleAssignment assignment) {
		if (!server.isSameThread()) throw new IllegalStateException("Role reveal cancellation must run on the server thread");
		for (UUID playerId : assignment.participantIds()) {
			PendingReveal reveal = pending.remove(playerId);
			ServerPlayer player = server.getPlayerList().getPlayer(playerId);
			if (reveal != null && player != null && player.connection == reveal.connection())
				player.connection.send(new ClientboundClearTitlesPacket(false));
			if (player != null) {
				sounds.stop(player, PresentationSoundPayloadV1.Cue.ROLE_SUSPENSE);
				sounds.stop(player, PresentationSoundPayloadV1.Cue.ROLE_REVEAL);
			}
		}
	}

	void playerDisconnected(UUID playerId) {
		pending.remove(playerId);
		sounds.playerDisconnected(playerId);
	}
	void clear() { pending.clear(); sounds.clear(); }

	private void showCountdown(ServerPlayer player, String number, ChatFormatting color, PendingReveal next) {
		player.connection.send(new ClientboundSetTitlesAnimationPacket(0, COUNTDOWN_TICKS, 0));
		player.connection.send(new ClientboundSetTitleTextPacket(Component.literal(number).withStyle(color)));
		pending.put(player.getUUID(), next);
	}

	private void showRole(ServerPlayer player, PendingReveal reveal) {
		pending.remove(player.getUUID());
		sounds.stop(player, PresentationSoundPayloadV1.Cue.ROLE_SUSPENSE);
		ChatFormatting roleColor = reveal.role().equals("A normal player") ? ChatFormatting.GREEN : ChatFormatting.RED;
		player.connection.send(new ClientboundSetTitlesAnimationPacket(10, 60, 10));
		player.connection.send(new ClientboundSetTitleTextPacket(Component.literal(reveal.role()).withStyle(roleColor)));
		if (reveal.codeword() != null) player.connection.send(new ClientboundSetSubtitleTextPacket(
				Component.literal("Codeword: " + reveal.codeword()).withStyle(ChatFormatting.GOLD)));
		sounds.play(player, PresentationSoundPayloadV1.Cue.ROLE_REVEAL);
	}

	private enum Stage { COUNTDOWN_THREE, COUNTDOWN_TWO, COUNTDOWN_ONE, REVEAL }
	private record PendingReveal(ServerGamePacketListenerImpl connection, long nextAtTick, Stage stage,
			String role, String codeword) { }
}
