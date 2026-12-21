package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.task.TaskAssignment;
import com.decalf.sessioncore.domain.task.TaskStatus;
import com.decalf.sessioncore.fabric.network.TaskPresentationPayloadV1;
import com.decalf.sessioncore.fabric.network.TaskPresentationSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundClearTitlesPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Tracks current assignments and explicitly requested private task distributions. */
final class TaskPresentationCoordinator {
	private final MinecraftServer server;
	private final TaskPresentationSender sender;
	private final Map<UUID, RecipientState> recipients = new HashMap<>();
	private final Map<UUID, DelayedDistribution> delayedDistributions = new HashMap<>();

	TaskPresentationCoordinator(MinecraftServer server, TaskPresentationSender sender) {
		this.server = Objects.requireNonNull(server, "server");
		this.sender = Objects.requireNonNull(sender, "sender");
	}

	void observeCommitted(GameState before, GameState committed) {
		assertServerThread();
		for (Map.Entry<UUID, RecipientState> entry : Map.copyOf(recipients).entrySet()) {
			UUID playerId = entry.getKey();
			RecipientState previous = entry.getValue();
			TaskAssignment current = assignmentFor(playerId, committed);
			boolean replaced = current != null && previous.observedAssignment() != null
					&& !current.id().equals(previous.observedAssignment());
			if (current == null || committed.phase() == SessionPhase.ENDED || current.status() == TaskStatus.VOIDED) {
				cancelDelayedDistribution(playerId);
				cancelIfCurrentConnection(playerId, previous);
				recipients.remove(playerId);
			} else if (replaced) {
				cancelDelayedDistribution(playerId);
				cancelIfCurrentConnection(playerId, previous);
				// Let the accepted-state pass below create the new permit once, after old A is canceled.
				recipients.remove(playerId);
			} else {
				recipients.put(playerId, new RecipientState(current.id(), committed.revision(), previous.sentConnection()));
			}
		}
		for (Duo duo : committed.duos().values()) {
			TaskAssignment oldTask = before.taskAssignmentsByDuo().get(duo.id());
			TaskAssignment task = committed.taskAssignmentsByDuo().get(duo.id());
			if (task == null || task.status() == TaskStatus.VOIDED || committed.phase() != SessionPhase.ACTIVE) continue;
			if (oldTask != null && oldTask.id().equals(task.id())) continue;
			rememberNewAssignment(duo.playerA(), task, committed.revision());
			rememberNewAssignment(duo.playerB(), task, committed.revision());
		}
	}

	void playerDisconnected(UUID playerId) {
		assertServerThread();
		delayedDistributions.remove(playerId);
		RecipientState state = recipients.get(playerId);
		if (state == null) return;
		recipients.put(playerId, new RecipientState(state.observedAssignment(), state.revision(), null));
		sender.playerDisconnected(playerId);
	}

	void clear() {
		assertServerThread();
		for (UUID playerId : java.util.List.copyOf(delayedDistributions.keySet())) cancelDelayedDistribution(playerId);
		recipients.clear();
		sender.clear();
	}

	boolean beginManualDistribution(ServerPlayer player, TaskAssignment assignment, long revision, long currentTick) {
		assertServerThread();
		if (!sender.supports(player)) return false;
		UUID playerId = player.getUUID();
		RecipientState state = recipients.get(playerId);
		if (state == null || !assignment.id().equals(state.observedAssignment())) {
			state = new RecipientState(assignment.id(), revision, null);
		}
		state = new RecipientState(assignment.id(), Math.max(state.revision(), revision), state.sentConnection());
		recipients.put(playerId, state);
		player.connection.send(new ClientboundSetTitlesAnimationPacket(10, 30, 0));
		player.connection.send(new ClientboundSetTitleTextPacket(Component.literal("your secret is ...")
				.withStyle(ChatFormatting.RED)));
		delayedDistributions.put(playerId, new DelayedDistribution(assignment.id(), player.connection,
				revision, currentTick + 40, DistributionStage.WAITING_FOR_REVEAL));
		return true;
	}

	List<BookRelease> tick(long currentTick) {
		assertServerThread();
		List<BookRelease> bookReleases = new ArrayList<>();
		for (Map.Entry<UUID, DelayedDistribution> entry : Map.copyOf(delayedDistributions).entrySet()) {
			DelayedDistribution pending = entry.getValue();
			if (currentTick < pending.revealAtTick()) continue;
			ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
			RecipientState state = recipients.get(entry.getKey());
			if (player == null || player.connection != pending.connection() || state == null
					|| !state.observedAssignment().equals(pending.assignmentId())) {
				cancelDelayedDistribution(entry.getKey());
				continue;
			}
			if (pending.stage() == DistributionStage.WAITING_FOR_REVEAL) {
				delayedDistributions.put(entry.getKey(), new DelayedDistribution(pending.assignmentId(),
						pending.connection(), pending.revision(), currentTick + 40, DistributionStage.WAITING_FOR_BOOK));
				player.connection.send(new ClientboundClearTitlesPacket(false));
				recipients.put(entry.getKey(), new RecipientState(state.observedAssignment(), state.revision(), player.connection));
				sender.send(player, TaskPresentationPayloadV1.Operation.REVEAL, pending.assignmentId());
			} else {
				delayedDistributions.remove(entry.getKey());
				bookReleases.add(new BookRelease(entry.getKey(), pending.assignmentId(), pending.revision()));
			}
		}
		return List.copyOf(bookReleases);
	}

	TaskPresentationSender.SendResult sendTestAnimation(ServerPlayer player) {
		assertServerThread();
		return sender.send(player, TaskPresentationPayloadV1.Operation.REVEAL, UUID.randomUUID());
	}

	private void rememberNewAssignment(UUID playerId, TaskAssignment assignment, long revision) {
		RecipientState prior = recipients.get(playerId);
		if (prior != null && assignment.id().equals(prior.observedAssignment())) return;
		recipients.put(playerId, new RecipientState(assignment.id(), revision, null));
	}

	private void cancelIfCurrentConnection(UUID playerId, RecipientState state) {
		if (state.sentConnection() == null) return;
		ServerPlayer player = server.getPlayerList().getPlayer(playerId);
		if (player != null && player.connection == state.sentConnection()) {
			sender.send(player, TaskPresentationPayloadV1.Operation.CANCEL, state.observedAssignment());
		}
	}

	private void cancelDelayedDistribution(UUID playerId) {
		DelayedDistribution pending = delayedDistributions.remove(playerId);
		if (pending == null) return;
		ServerPlayer player = server.getPlayerList().getPlayer(playerId);
		if (player != null && player.connection == pending.connection()) {
			player.connection.send(new ClientboundClearTitlesPacket(false));
		}
	}

	private static TaskAssignment assignmentFor(UUID playerId, GameState state) {
		for (Duo duo : state.duos().values()) {
			if (!duo.playerA().equals(playerId) && !duo.playerB().equals(playerId)) continue;
			TaskAssignment assignment = state.taskAssignmentsByDuo().get(duo.id());
			return assignment != null && assignment.sessionNumber() == state.sessionNumber() ? assignment : null;
		}
		return null;
	}

	private void assertServerThread() {
		if (!server.isSameThread()) throw new IllegalStateException("Task presentation coordination must run on the server thread");
	}

	enum DistributionStage { WAITING_FOR_REVEAL, WAITING_FOR_BOOK }
	private record DelayedDistribution(UUID assignmentId, ServerGamePacketListenerImpl connection,
			long revision, long revealAtTick, DistributionStage stage) { }
	record BookRelease(UUID playerId, UUID assignmentId, long committedRevision) { }
	private record RecipientState(UUID observedAssignment, long revision,
			ServerGamePacketListenerImpl sentConnection) { }
}
