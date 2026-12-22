package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.SessionCore;
import com.decalf.sessioncore.application.EffectSink;
import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.GameAction;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.PlannedEffect;
import com.decalf.sessioncore.domain.PendingPartnerDeath;
import com.decalf.sessioncore.domain.RoleAssignment;
import com.decalf.sessioncore.domain.task.TaskAssignment;
import com.decalf.sessioncore.domain.Notice;
import com.decalf.sessioncore.presentation.NoticeText;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.level.GameType;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.Set;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import java.util.function.BiConsumer;

/** Executes only post-commit Minecraft effects and owns the synchronous death recursion guard. */
final class MinecraftEffects implements EffectSink {
	private final MinecraftServer server;
	private final Consumer<GameAction.AcknowledgeNotices> acknowledgmentQueue;
	private final Consumer<UUID> noticeDeliveryQueue;
	private final Consumer<TaskProjectionRequest> taskProjectionQueue;
	private final BooleanSupplier forcedDeathAllowed;
	private final BiConsumer<GameState, GameState> taskPresentationCommit;
	private final Consumer<RoleAssignment> roleRevealQueue;
	private final Consumer<RoleAssignment> roleRevealCancel;
	private final ForcedDeathScope forcedDeathScope = new ForcedDeathScope();
	private final Set<UUID> managedSpectators = new LinkedHashSet<>();

	MinecraftEffects(MinecraftServer server, Consumer<GameAction.AcknowledgeNotices> acknowledgmentQueue,
			Consumer<UUID> noticeDeliveryQueue, Consumer<TaskProjectionRequest> taskProjectionQueue,
			BooleanSupplier forcedDeathAllowed, BiConsumer<GameState, GameState> taskPresentationCommit,
			Consumer<RoleAssignment> roleRevealQueue, Consumer<RoleAssignment> roleRevealCancel) {
		this.server = Objects.requireNonNull(server, "server");
		this.acknowledgmentQueue = Objects.requireNonNull(acknowledgmentQueue, "acknowledgmentQueue");
		this.noticeDeliveryQueue = Objects.requireNonNull(noticeDeliveryQueue, "noticeDeliveryQueue");
		this.taskProjectionQueue = Objects.requireNonNull(taskProjectionQueue, "taskProjectionQueue");
		this.forcedDeathAllowed = Objects.requireNonNull(forcedDeathAllowed, "forcedDeathAllowed");
		this.taskPresentationCommit = Objects.requireNonNull(taskPresentationCommit, "taskPresentationCommit");
		this.roleRevealQueue = Objects.requireNonNull(roleRevealQueue, "roleRevealQueue");
		this.roleRevealCancel = Objects.requireNonNull(roleRevealCancel, "roleRevealCancel");
	}

	@Override public void apply(GameAction action, GameState before, GameState committed) { }

	@Override
	public void apply(GameAction action, GameState before, GameState committed, List<PlannedEffect> plannedEffects) {
		if (!server.isSameThread()) throw new IllegalStateException("Minecraft effects must run on the server thread");
		queueChangedTaskProjections(before, committed);
		taskPresentationCommit.accept(before, committed);
		if (before.roleAssignment() != null && (committed.roleAssignment() == null
				|| !before.roleAssignment().id().equals(committed.roleAssignment().id()))) {
			roleRevealCancel.accept(before.roleAssignment());
			deliverRoleEnded(before.roleAssignment());
		}
		List<String> failures = new ArrayList<>();
		for (PlannedEffect effect : plannedEffects) {
			if (effect instanceof PlannedEffect.EliminationLightning lightning) {
				try {
					execute(lightning);
				} catch (RuntimeException failure) {
					String description = "event=" + lightning.eventId() + " player=" + lightning.playerId()
							+ " failure=" + failure.getClass().getSimpleName();
					SessionCore.LOGGER.error("SessionCore elimination lightning effect failed ({})", description, failure);
					failures.add(description);
				}
			} else if (effect instanceof PlannedEffect.ForcePartnerDeath forceDeath) {
				try {
					execute(forceDeath, committed);
				} catch (RuntimeException failure) {
					String description = "event=" + forceDeath.eventId() + " target=" + forceDeath.targetId()
							+ " failure=" + failure.getClass().getSimpleName();
					SessionCore.LOGGER.error("SessionCore partner-death effect failed ({})", description, failure);
					failures.add(description);
				}
			} else if (effect instanceof PlannedEffect.DeliverTaskAssignment assignmentEffect) {
				TaskAssignment assignment = committed.taskAssignmentsByDuo().get(assignmentEffect.duoId());
				Duo duo = committed.duos().get(assignmentEffect.duoId());
				if (assignment != null && assignment.id().equals(assignmentEffect.assignmentId())
						&& assignment.sessionNumber() == committed.sessionNumber()
						&& duo != null && isMemberPair(duo, assignmentEffect.playerA(), assignmentEffect.playerB())) {
					TaskProjectionRequest playerA = TaskProjectionRequest.liveAssignment(duo.playerA(), assignment.id(),
							duo.id(), assignment.sessionNumber(), committed.revision());
					TaskProjectionRequest playerB = TaskProjectionRequest.liveAssignment(duo.playerB(), assignment.id(),
							duo.id(), assignment.sessionNumber(), committed.revision());
					taskProjectionQueue.accept(playerA);
					taskProjectionQueue.accept(playerB);
				}
			} else if (effect instanceof PlannedEffect.DeliverRole roleEffect) {
				RoleAssignment role = committed.roleAssignment();
				if (role != null && role.id().equals(roleEffect.assignmentId())) roleRevealQueue.accept(role);
			}
		}
		if (action instanceof GameAction.PlayerDied death) {
			committed.noticesByPlayer().values().stream().flatMap(List::stream)
					.filter(notice -> notice.eventId().equals(death.eventId()))
					.map(Notice::recipientId).distinct().forEach(noticeDeliveryQueue);
		}
		reconcileEliminationModes(before, committed);
		if (!failures.isEmpty()) throw new IllegalStateException("Post-commit death effect failed: " + String.join(", ", failures));
	}

	void reconcileEliminationMode(ServerPlayer player, GameState state) {
		if (state.settings().eliminationPolicy() != com.decalf.sessioncore.domain.EliminationPolicy.SPECTATOR) {
			restoreSurvivalIfManaged(player.getUUID());
			return;
		}
		Duo duo = state.findDuoByPlayer(player.getUUID()).orElse(null);
		if (duo != null && duo.remainingTicks() == 0) setSpectatorIfNeeded(player);
		else restoreSurvivalIfManaged(player.getUUID());
	}

	private void reconcileEliminationModes(GameState before, GameState committed) {
		if (committed.settings().eliminationPolicy() != com.decalf.sessioncore.domain.EliminationPolicy.SPECTATOR) {
			for (UUID playerId : Set.copyOf(managedSpectators)) restoreSurvivalIfManaged(playerId);
			return;
		}
		for (Duo duo : committed.duos().values()) {
			if (duo.remainingTicks() == 0) {
				setSpectatorIfOnline(duo.playerA());
				setSpectatorIfOnline(duo.playerB());
				continue;
			}
			Duo previous = before.duos().get(duo.id());
			if (previous != null && previous.remainingTicks() == 0) {
				restoreSurvivalIfManaged(duo.playerA());
				restoreSurvivalIfManaged(duo.playerB());
			}
		}
		for (Duo previous : before.duos().values()) {
			if (previous.remainingTicks() != 0 || committed.duos().containsKey(previous.id())) continue;
			restoreSurvivalIfManaged(previous.playerA());
			restoreSurvivalIfManaged(previous.playerB());
		}
	}

	private void setSpectatorIfOnline(UUID playerId) {
		ServerPlayer player = server.getPlayerList().getPlayer(playerId);
		if (player != null) setSpectatorIfNeeded(player);
	}

	private void setSpectatorIfNeeded(ServerPlayer player) {
		if (player.gameMode.getGameModeForPlayer() != GameType.SPECTATOR) {
			player.gameMode.changeGameModeForPlayer(GameType.SPECTATOR);
			if (player.gameMode.getGameModeForPlayer() == GameType.SPECTATOR)
				managedSpectators.add(player.getUUID());
		}
	}

	private void restoreSurvivalIfManaged(UUID playerId) {
		if (!managedSpectators.contains(playerId)) return;
		ServerPlayer player = server.getPlayerList().getPlayer(playerId);
		if (player == null) return;
		managedSpectators.remove(playerId);
		if (player.gameMode.getGameModeForPlayer() == GameType.SPECTATOR)
			player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
	}

	private void deliverRoleEnded(RoleAssignment role) {
		if (!server.isSameThread()) throw new IllegalStateException("Role delivery must run on the server thread");
		for (UUID memberId : role.memberIds()) {
			ServerPlayer player = server.getPlayerList().getPlayer(memberId);
			if (player != null) player.sendSystemMessage(Component.literal("Historical notice (Session "
					+ role.sessionNumber() + "): your previous SessionCore role is no longer current."));
		}
	}

	void deliverBacklog(ServerPlayer player, GameState state) {
		Objects.requireNonNull(player, "player");
		deliver(state.noticesByPlayer().getOrDefault(player.getUUID(), List.of()));
	}

	private void deliver(List<Notice> notices) {
		if (!server.isSameThread()) throw new IllegalStateException("Notice delivery must run on the server thread");
		java.util.Map<UUID, java.util.Set<UUID>> handedOff = new java.util.HashMap<>();
		for (Notice notice : notices) {
			ServerPlayer recipient = server.getPlayerList().getPlayer(notice.recipientId());
			if (recipient == null || !recipient.connection.isAcceptingMessages()) continue;
			try {
				recipient.connection.send(new ClientboundSystemChatPacket(Component.literal(NoticeText.format(notice)), false));
				handedOff.computeIfAbsent(notice.recipientId(), ignored -> new java.util.HashSet<>()).add(notice.id());
				SessionCore.LOGGER.info("Handed off private notice {} to player {}", notice.id(), notice.recipientId());
			} catch (RuntimeException failure) {
				SessionCore.LOGGER.warn("Could not hand off private notice {} to {}", notice.id(), notice.recipientId(), failure);
			}
		}
		handedOff.forEach((recipientId, noticeIds) -> {
			try {
				acknowledgmentQueue.accept(new GameAction.AcknowledgeNotices(recipientId, Set.copyOf(noticeIds)));
			} catch (RuntimeException failure) {
				SessionCore.LOGGER.warn("Could not queue acknowledgment for notices sent to {}", recipientId, failure);
			}
		});
	}

	boolean suppressSyntheticDeath(UUID victimId) {
		return forcedDeathScope.suppress(victimId);
	}

	boolean reconcilePendingPartnerDeath(PendingPartnerDeath marker, GameState current) {
		if (!server.isSameThread()) throw new IllegalStateException("Minecraft effects must run on the server thread");
		if (!forcedDeathAllowed.getAsBoolean()) return false;
		Duo duo = current.duos().get(marker.duoId());
		if (duo == null || !isMemberPair(duo, marker.victimId(), marker.targetId())) return true;
		ServerPlayer target = server.getPlayerList().getPlayer(marker.targetId());
		if (target == null) return false;
		if (!target.isAlive() || target.isDeadOrDying()) return true;
		boolean callbackObserved = forcedDeathScope.run(target.getUUID(), () -> target.kill(target.level()));
		if (!callbackObserved) throw new IllegalStateException("AFTER_DEATH did not run synchronously for pending partner death");
		SessionCore.LOGGER.info("SessionCore pending partner death applied (event={}, duo={}, target={})",
				marker.eventId(), marker.duoId(), marker.targetId());
		return true;
	}

	private void execute(PlannedEffect.ForcePartnerDeath effect, GameState committed) {
		if (!server.isSameThread()) throw new IllegalStateException("Minecraft effects must run on the server thread");
		if (!forcedDeathAllowed.getAsBoolean()) {
			skip(effect, "keepInventory policy is degraded; producer repair required");
			return;
		}
		Duo duo = committed.duos().get(effect.duoId());
		if (committed.phase() != com.decalf.sessioncore.domain.SessionPhase.ACTIVE || duo == null
				|| !isMemberPair(duo, effect.victimId(), effect.targetId())) {
			skip(effect, "duo association or active session no longer matches");
			return;
		}
		ServerPlayer target = server.getPlayerList().getPlayer(effect.targetId());
		if (target == null) {
			skip(effect, "target is offline");
			return;
		}
		if (!target.isAlive() || target.isDeadOrDying()) {
			skip(effect, "target is already dead");
			return;
		}
		boolean callbackObserved = forcedDeathScope.run(target.getUUID(), () -> target.kill(target.level()));
		if (!callbackObserved) {
			throw new IllegalStateException("AFTER_DEATH did not run synchronously for the induced death");
		}
		SessionCore.LOGGER.info("SessionCore partner death applied (event={}, duo={}, target={})",
				effect.eventId(), effect.duoId(), effect.targetId());
	}

	private void execute(PlannedEffect.EliminationLightning effect) {
		if (!server.isSameThread()) throw new IllegalStateException("Elimination lightning must run on the server thread");
		ServerPlayer victim = server.getPlayerList().getPlayer(effect.playerId());
		if (victim == null || !(victim.level() instanceof ServerLevel level)) {
			SessionCore.LOGGER.info("Skipped elimination lightning (event={}, player={}, reason=death location unavailable)",
					effect.eventId(), effect.playerId());
			return;
		}
		EntityType<?> lightningType = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace("lightning_bolt"));
		if (lightningType == null) throw new IllegalStateException("Minecraft lightning entity type is unavailable");
		if (!(lightningType.create(level, EntitySpawnReason.TRIGGERED) instanceof LightningBolt bolt))
			throw new IllegalStateException("Minecraft lightning entity type did not create a lightning bolt");
		bolt.setVisualOnly(true);
		bolt.setPos(victim.getX(), victim.getY(), victim.getZ());
		if (!level.addFreshEntity(bolt)) throw new IllegalStateException("Minecraft rejected the visual lightning entity");
		SessionCore.LOGGER.info("Created visual elimination lightning (event={}, player={})", effect.eventId(), effect.playerId());
	}

	private static boolean isMemberPair(Duo duo, UUID victimId, UUID targetId) {
		return duo.playerA().equals(victimId) && duo.playerB().equals(targetId)
				|| duo.playerB().equals(victimId) && duo.playerA().equals(targetId);
	}

	private void queueChangedTaskProjections(GameState before, GameState committed) {
		Set<UUID> affected = new HashSet<>();
		Set<UUID> duoIds = new HashSet<>(before.duos().keySet());
		duoIds.addAll(committed.duos().keySet());
		for (UUID duoId : duoIds) {
			Duo oldDuo = before.duos().get(duoId);
			Duo newDuo = committed.duos().get(duoId);
			if (!sameMembers(oldDuo, newDuo)) {
				addMembers(affected, oldDuo);
				addMembers(affected, newDuo);
			}
			TaskAssignment oldAssignment = before.taskAssignmentsByDuo().get(duoId);
			TaskAssignment newAssignment = committed.taskAssignmentsByDuo().get(duoId);
			if (!sameBookProjection(oldAssignment, newAssignment)) {
				addMembers(affected, oldDuo);
				addMembers(affected, newDuo);
			}
		}
		affected.forEach(playerId -> taskProjectionQueue.accept(TaskProjectionRequest.reconcile(playerId)));
	}

	private static boolean sameMembers(Duo left, Duo right) {
		return left != null && right != null && left.playerA().equals(right.playerA())
				&& left.playerB().equals(right.playerB());
	}

	private static void addMembers(Set<UUID> playerIds, Duo duo) {
		if (duo == null) return;
		playerIds.add(duo.playerA());
		playerIds.add(duo.playerB());
	}

	private static boolean sameBookProjection(TaskAssignment left, TaskAssignment right) {
		return left != null && right != null && left.id().equals(right.id())
				&& left.sessionNumber() == right.sessionNumber() && left.status() == right.status()
				&& left.definition().equals(right.definition());
	}

	private static void skip(PlannedEffect.ForcePartnerDeath effect, String reason) {
		SessionCore.LOGGER.info("SessionCore partner death skipped (event={}, duo={}, target={}, reason={})",
				effect.eventId(), effect.duoId(), effect.targetId(), reason);
	}
}
