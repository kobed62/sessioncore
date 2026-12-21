package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.SharedFoodRules;
import com.decalf.sessioncore.domain.SharedFoodRules.Snapshot;
import com.decalf.sessioncore.mixin.FoodDataAccessor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.food.FoodData;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Keeps the live food values of an active soulmate pair in step. */
final class SharedFoodController {
	private final MinecraftServer server;
	private final Set<UUID> pendingReconciliations = new LinkedHashSet<>();
	private final Map<UUID, Float> deniedRegenerationExhaustion = new HashMap<>();

	SharedFoodController(MinecraftServer server) {
		this.server = Objects.requireNonNull(server, "server");
	}

	void queueReconciliation(UUID playerId) {
		assertServerThread();
		pendingReconciliations.add(Objects.requireNonNull(playerId, "playerId"));
	}

	void playerDisconnected(UUID playerId) {
		assertServerThread();
		pendingReconciliations.remove(playerId);
		deniedRegenerationExhaustion.remove(playerId);
	}

	void reconcileOnlineDuos(GameState state) {
		assertServerThread();
		for (Duo duo : state.duos().values()) reconcile(duo);
		pendingReconciliations.clear();
	}

	void reconcileQueuedPlayers(GameState state) {
		assertServerThread();
		if (pendingReconciliations.isEmpty()) return;
		for (UUID playerId : Set.copyOf(pendingReconciliations)) {
			ServerPlayer player = server.getPlayerList().getPlayer(playerId);
			if (player == null) continue;
			pendingReconciliations.remove(playerId);
			Duo duo = findDuo(state, playerId);
			if (duo != null) reconcile(duo);
		}
	}

	void beforePlayerTick(ServerPlayer player, GameState state) {
		assertServerThread();
		Duo duo = activeDuo(state, player);
		if (duo == null) return;
		ServerPlayer partner = onlineLivingPartner(duo, player);
		if (partner == null) return;
		apply(player, partner, SharedFoodRules.reconcile(snapshot(player), snapshot(partner)));
	}

	void afterPlayerTick(ServerPlayer player, GameState state) {
		assertServerThread();
		Float exhaustionBeforeDeniedRegeneration = deniedRegenerationExhaustion.remove(player.getUUID());
		if (exhaustionBeforeDeniedRegeneration != null) setExhaustion(player, exhaustionBeforeDeniedRegeneration);
		Duo duo = activeDuo(state, player);
		if (duo == null) return;
		ServerPlayer partner = onlineLivingPartner(duo, player);
		if (partner == null) return;
		apply(player, partner, snapshot(player));
	}

	void afterFoodConsumed(ServerPlayer player, GameState state) {
		assertServerThread();
		Duo duo = activeDuo(state, player);
		if (duo == null) return;
		ServerPlayer partner = onlineLivingPartner(duo, player);
		if (partner != null) apply(player, partner, snapshot(player));
	}

	void suppressNaturalRegenerationExhaustion(ServerPlayer player) {
		assertServerThread();
		deniedRegenerationExhaustion.put(player.getUUID(), exhaustion(player));
	}

	void clear() {
		assertServerThread();
		pendingReconciliations.clear();
		deniedRegenerationExhaustion.clear();
	}

	private void reconcile(Duo duo) {
		ServerPlayer playerA = server.getPlayerList().getPlayer(duo.playerA());
		ServerPlayer playerB = server.getPlayerList().getPlayer(duo.playerB());
		if (playerA == null || playerB == null || !playerA.isAlive() || playerA.isDeadOrDying()
				|| !playerB.isAlive() || playerB.isDeadOrDying()) return;
		apply(playerA, playerB, SharedFoodRules.reconcile(snapshot(playerA), snapshot(playerB)));
	}

	private ServerPlayer onlineLivingPartner(Duo duo, ServerPlayer player) {
		ServerPlayer partner = server.getPlayerList().getPlayer(partnerId(duo, player.getUUID()));
		return partner != null && partner.isAlive() && !partner.isDeadOrDying() ? partner : null;
	}

	private static void apply(ServerPlayer first, ServerPlayer second, Snapshot snapshot) {
		apply(first, snapshot);
		apply(second, snapshot);
	}

	private static void apply(ServerPlayer player, Snapshot snapshot) {
		FoodData food = player.getFoodData();
		food.setFoodLevel(snapshot.foodLevel());
		food.setSaturation(snapshot.saturation());
		setExhaustion(player, snapshot.exhaustion());
	}

	private static Snapshot snapshot(ServerPlayer player) {
		FoodData food = player.getFoodData();
		return SharedFoodRules.snapshot(food.getFoodLevel(), food.getSaturationLevel(), exhaustion(player));
	}

	private static float exhaustion(ServerPlayer player) {
		return ((FoodDataAccessor) player.getFoodData()).sessioncore$getExhaustionLevel();
	}

	private static void setExhaustion(ServerPlayer player, float value) {
		((FoodDataAccessor) player.getFoodData()).sessioncore$setExhaustionLevel(value);
	}

	private static Duo activeDuo(GameState state, ServerPlayer player) {
		return isActive(state) ? findDuo(state, player.getUUID()) : null;
	}

	private static boolean isActive(GameState state) {
		return state.phase() == SessionPhase.ACTIVE;
	}

	private static Duo findDuo(GameState state, UUID playerId) {
		return state.duos().values().stream()
				.filter(duo -> duo.playerA().equals(playerId) || duo.playerB().equals(playerId))
				.findFirst().orElse(null);
	}

	private static UUID partnerId(Duo duo, UUID playerId) {
		return duo.playerA().equals(playerId) ? duo.playerB() : duo.playerA();
	}

	private void assertServerThread() {
		if (!server.isSameThread()) throw new IllegalStateException("Shared food must be accessed on the server thread");
	}
}
