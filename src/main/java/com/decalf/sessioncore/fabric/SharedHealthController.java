package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.SharedHealthRules;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Server-thread adapter for the live Minecraft health values of linked players. */
final class SharedHealthController {
	private static final double SOLO_MAX_HEALTH = 20.0;
	private static final double DUO_MAX_HEALTH = 40.0;
	private final MinecraftServer server;
	private final Map<UUID, ArrayDeque<Float>> healthBeforeDamage = new HashMap<>();
	private final Set<UUID> pendingReconciliations = new LinkedHashSet<>();
	private final Map<UUID, UUID> naturalHealingDriverByDuo = new HashMap<>();

	SharedHealthController(MinecraftServer server) {
		this.server = Objects.requireNonNull(server, "server");
	}

	void queueReconciliation(UUID playerId) {
		assertServerThread();
		pendingReconciliations.add(Objects.requireNonNull(playerId, "playerId"));
	}

	void playerDisconnected(UUID playerId) {
		assertServerThread();
		pendingReconciliations.remove(playerId);
		healthBeforeDamage.remove(playerId);
		naturalHealingDriverByDuo.values().removeIf(playerId::equals);
	}

	void reconcileOnlineDuos(GameState state) {
		assertServerThread();
		naturalHealingDriverByDuo.clear();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			Duo duo = state.findDuoByPlayer(player.getUUID()).orElse(null);
			applyMaximumHealth(player, duo == null ? SOLO_MAX_HEALTH : DUO_MAX_HEALTH);
		}
		for (Duo duo : state.duos().values()) reconcile(duo);
		pendingReconciliations.clear();
	}

	void initializeDuoHealth(Duo duo) {
		assertServerThread();
		for (UUID playerId : Set.of(duo.playerA(), duo.playerB())) {
			ServerPlayer player = server.getPlayerList().getPlayer(playerId);
			if (player == null) continue;
			applyMaximumHealth(player, DUO_MAX_HEALTH);
			player.setHealth(player.getMaxHealth());
		}
	}

	void reconcileQueuedPlayers(GameState state) {
		assertServerThread();
		if (pendingReconciliations.isEmpty()) return;
		for (UUID playerId : Set.copyOf(pendingReconciliations)) {
			ServerPlayer player = server.getPlayerList().getPlayer(playerId);
			if (player == null) continue;
			pendingReconciliations.remove(playerId);
			Duo duo = state.findDuoByPlayer(playerId).orElse(null);
			applyMaximumHealth(player, duo == null ? SOLO_MAX_HEALTH : DUO_MAX_HEALTH);
			if (duo != null) reconcile(duo);
		}
	}

	void captureBeforeDamage(ServerPlayer player, GameState state) {
		assertServerThread();
		if (!isActive(state)) return;
		Duo duo = state.findDuoByPlayer(player.getUUID()).orElse(null);
		if (duo == null) return;
		ServerPlayer partner = server.getPlayerList().getPlayer(partnerId(duo, player.getUUID()));
		if (partner == null) return;
		reconcile(duo);
		healthBeforeDamage.computeIfAbsent(player.getUUID(), ignored -> new ArrayDeque<>()).addLast(player.getHealth());
	}

	void applyObservedDamage(ServerPlayer damagedPlayer, DamageSource damageSource, GameState state) {
		assertServerThread();
		ArrayDeque<Float> observations = healthBeforeDamage.get(damagedPlayer.getUUID());
		if (observations == null || observations.isEmpty()) return;
		float healthBefore = observations.removeLast();
		if (observations.isEmpty()) healthBeforeDamage.remove(damagedPlayer.getUUID());
		if (!isActive(state)) return;

		float sourceHealthAfter = damagedPlayer.getHealth();
		if (sourceHealthAfter >= healthBefore) return;
		Duo duo = state.findDuoByPlayer(damagedPlayer.getUUID()).orElse(null);
		if (duo == null) return;
		ServerPlayer partner = server.getPlayerList().getPlayer(partnerId(duo, damagedPlayer.getUUID()));
		if (partner == null || !partner.isAlive() || partner.isDeadOrDying()) return;
		float sharedHealth = SharedHealthRules.afterDamage(healthBefore, sourceHealthAfter, partner.getHealth(),
				damagedPlayer.getMaxHealth(), partner.getMaxHealth());
		damagedPlayer.setHealth(sharedHealth);
		partner.setHealth(sharedHealth);
		Vec3 damageOrigin = damageSource.getSourcePosition();
		if (damageOrigin == null && damageSource.getDirectEntity() != null)
			damageOrigin = damageSource.getDirectEntity().position();
		if (damageOrigin == null) damageOrigin = partner.position();
		partner.indicateDamage(damageOrigin.x - partner.getX(), damageOrigin.z - partner.getZ());
		partner.level().broadcastDamageEvent(partner, damageSource);
	}

	void finishServerTick() {
		assertServerThread();
		// ALLOW_DAMAGE can run before a later Fabric listener cancels a hit, so unmatched frames expire here.
		healthBeforeDamage.clear();
	}

	boolean applyObservedHealing(ServerPlayer source, float healthBefore, float sourceHealthAfter, boolean natural,
			GameState state) {
		assertServerThread();
		if (!isActive(state) || sourceHealthAfter <= healthBefore) return false;
		Duo duo = state.findDuoByPlayer(source.getUUID()).orElse(null);
		if (duo == null) return false;
		ServerPlayer partner = server.getPlayerList().getPlayer(partnerId(duo, source.getUUID()));
		if (partner == null || !partner.isAlive() || partner.isDeadOrDying()) return false;

		if (natural && !isNaturalHealingDriver(duo, source, partner, healthBefore)) {
			return true;
		}

		float sharedHealth = SharedHealthRules.afterHealing(healthBefore, sourceHealthAfter, partner.getHealth(),
			source.getMaxHealth(), partner.getMaxHealth());
		source.setHealth(sharedHealth);
		partner.setHealth(sharedHealth);
		return false;
	}

	void clear() {
		assertServerThread();
		healthBeforeDamage.clear();
		pendingReconciliations.clear();
		naturalHealingDriverByDuo.clear();
	}

	void resetTransientState() {
		assertServerThread();
		healthBeforeDamage.clear();
		pendingReconciliations.clear();
		naturalHealingDriverByDuo.clear();
	}

	private boolean isNaturalHealingDriver(Duo duo, ServerPlayer source, ServerPlayer partner, float healthBefore) {
		UUID sourceId = source.getUUID();
		UUID driverId = naturalHealingDriverByDuo.get(duo.id());
		ServerPlayer driver = driverId == null ? null : server.getPlayerList().getPlayer(driverId);
		if (driver == null || !driver.isAlive() || driver.isDeadOrDying()) {
			naturalHealingDriverByDuo.put(duo.id(), sourceId);
			return true;
		}
		if (driverId.equals(sourceId)) return true;

		float commonHealth = SharedHealthRules.reconcile(healthBefore, source.getMaxHealth(),
				partner.getHealth(), partner.getMaxHealth());
		source.setHealth(commonHealth);
		partner.setHealth(commonHealth);
		return false;
	}

	private void reconcile(Duo duo) {
		ServerPlayer playerA = server.getPlayerList().getPlayer(duo.playerA());
		ServerPlayer playerB = server.getPlayerList().getPlayer(duo.playerB());
		if (playerA == null || playerB == null || !playerA.isAlive() || playerA.isDeadOrDying()
				|| !playerB.isAlive() || playerB.isDeadOrDying()) return;
		float sharedHealth = SharedHealthRules.reconcile(playerA.getHealth(), playerA.getMaxHealth(),
				playerB.getHealth(), playerB.getMaxHealth());
		playerA.setHealth(sharedHealth);
		playerB.setHealth(sharedHealth);
	}

	private static void applyMaximumHealth(ServerPlayer player, double maximum) {
		var attribute = player.getAttribute(Attributes.MAX_HEALTH);
		if (attribute == null || Double.compare(attribute.getBaseValue(), maximum) == 0) return;
		attribute.setBaseValue(maximum);
		if (player.getHealth() > player.getMaxHealth()) player.setHealth(player.getMaxHealth());
	}

	private static boolean isActive(GameState state) {
		return state.phase() == SessionPhase.ACTIVE;
	}

	private static UUID partnerId(Duo duo, UUID playerId) {
		return duo.playerA().equals(playerId) ? duo.playerB() : duo.playerA();
	}

	private void assertServerThread() {
		if (!server.isSameThread()) throw new IllegalStateException("Shared health must be accessed on the server thread");
	}
}
