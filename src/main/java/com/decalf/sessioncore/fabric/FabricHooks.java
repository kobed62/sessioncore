package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.SessionCore;
import com.decalf.sessioncore.configuration.ConfigLoadException;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

import java.util.UUID;

public final class FabricHooks {
	private ServerRuntime runtime;

	private FabricHooks() {
	}

	public static void register() {
		FabricHooks hooks = new FabricHooks();
		ServerLifecycleEvents.SERVER_STARTED.register(hooks::startServer);
		ServerLifecycleEvents.SERVER_STOPPING.register(hooks::stopServer);
		ServerTickEvents.END_SERVER_TICK.register(hooks::tickServer);
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
				hooks.updatePlayerPresence(server, handler.getPlayer().getUUID(), true));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
				hooks.updatePlayerPresence(server, handler.getPlayer().getUUID(), false));
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
			hooks.refreshPlayerHud(newPlayer.level().getServer(), newPlayer);
		});
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> hooks.observeDeath(entity, source));
		ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> hooks.captureHealthBeforeDamage(entity));
		ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damageTaken, blocked) ->
				hooks.applyObservedHealthDamage(entity, source));
		SharedHealingEvents.AFTER_HEAL.register(hooks::applyObservedHealing);
		SharedFoodEvents.BEFORE_PLAYER_TICK.register(hooks::beforePlayerFoodTick);
		SharedFoodEvents.AFTER_PLAYER_TICK.register(hooks::afterPlayerFoodTick);
		SharedFoodEvents.AFTER_EAT.register(hooks::afterFoodConsumed);
		CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) ->
				new ProducerCommands(() -> hooks.runtime).register(dispatcher));
	}

	private void startServer(MinecraftServer server) {
		if (runtime != null) {
			if (runtime.owns(server)) {
				SessionCore.LOGGER.warn("Ignoring duplicate server start callback");
				return;
			}

			stopServer(runtime.server());
		}

		ServerRuntime startingRuntime = new ServerRuntime(server);
		try {
			startingRuntime.start();
			runtime = startingRuntime;
		} catch (ConfigLoadException invalidConfig) {
			startingRuntime.close();
			SessionCore.LOGGER.error("SessionCore runtime was not started: {}", invalidConfig.getMessage());
		} catch (RuntimeException | Error failure) {
			startingRuntime.close();
			throw failure;
		}
	}

	private void stopServer(MinecraftServer server) {
		if (runtime == null || !runtime.owns(server)) {
			return;
		}

		ServerRuntime stoppingRuntime = runtime;
		runtime = null;
		stoppingRuntime.close();
	}

	private void tickServer(MinecraftServer server) {
		if (runtime != null && runtime.owns(server)) runtime.tick();
	}

	private void updatePlayerPresence(MinecraftServer server, UUID playerId, boolean online) {
		Runnable update = () -> {
			if (runtime == null || !runtime.owns(server)) return;
			if (online) runtime.playerJoined(playerId);
			else runtime.playerDisconnected(playerId);
		};
		if (server.isSameThread()) update.run();
		else server.execute(update);
	}

	private void refreshPlayerHud(MinecraftServer server, net.minecraft.server.level.ServerPlayer player) {
		Runnable refresh = () -> {
			if (runtime != null && runtime.owns(server)) runtime.playerRespawned(player);
		};
		if (server.isSameThread()) refresh.run();
		else server.execute(refresh);
	}

	private void observeDeath(LivingEntity entity, DamageSource source) {
		if (!(entity instanceof ServerPlayer player)) return;
		MinecraftServer server = player.level().getServer();
		if (runtime != null && runtime.owns(server)) runtime.playerDied(player, source);
	}

	private boolean captureHealthBeforeDamage(LivingEntity entity) {
		if (entity instanceof ServerPlayer player && runtime != null && runtime.owns(player.level().getServer())) {
			runtime.captureHealthBeforeDamage(player);
		}
		return true;
	}

	private void applyObservedHealthDamage(LivingEntity entity, DamageSource source) {
		if (entity instanceof ServerPlayer player && runtime != null && runtime.owns(player.level().getServer())) {
			runtime.applyObservedHealthDamage(player, source);
		}
	}

	private void applyObservedHealing(ServerPlayer player, float healthBefore, float healthAfter, boolean natural) {
		MinecraftServer server = player.level().getServer();
		if (runtime != null && runtime.owns(server)) {
			runtime.applyObservedHealing(player, healthBefore, healthAfter, natural);
		}
	}

	private void beforePlayerFoodTick(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		if (runtime != null && runtime.owns(server)) runtime.beforePlayerFoodTick(player);
	}

	private void afterPlayerFoodTick(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		if (runtime != null && runtime.owns(server)) runtime.afterPlayerFoodTick(player);
	}

	private void afterFoodConsumed(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		if (runtime != null && runtime.owns(server)) runtime.afterFoodConsumed(player);
	}
}
