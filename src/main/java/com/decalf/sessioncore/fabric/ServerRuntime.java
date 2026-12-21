package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.SessionCore;
import com.decalf.sessioncore.application.CheckpointCoordinator;
import com.decalf.sessioncore.application.GameService;
import com.decalf.sessioncore.application.GameServiceBootstrap;
import com.decalf.sessioncore.application.GameplayTicker;
import com.decalf.sessioncore.audit.JsonlAuditSink;
import com.decalf.sessioncore.configuration.ConfigLoadException;
import com.decalf.sessioncore.configuration.ConfigLoader;
import com.decalf.sessioncore.configuration.ConfigSnapshot;
import com.decalf.sessioncore.domain.GameAction;
import com.decalf.sessioncore.domain.PendingPartnerDeath;
import com.decalf.sessioncore.persistence.JsonStateStore;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Objects;
import java.util.UUID;

public final class ServerRuntime implements AutoCloseable {
	private final MinecraftServer server;
	private final Path worldRoot;
	private final Path configDirectory;
	private ConfigSnapshot configSnapshot;
	private GameService gameService;
	private MinecraftEffects minecraftEffects;
	private final ArrayDeque<GameAction.AcknowledgeNotices> pendingNoticeAcknowledgements = new ArrayDeque<>();
	private final Set<UUID> pendingNoticeDeliveries = new LinkedHashSet<>();
	private CheckpointCoordinator checkpoints;
	private String startupDiagnostic;
	private String lastDeathEffectOutcome = "none";
	private String unresolvedDeathDiagnostic;
	private final OnlinePlayerPresence onlinePlayers = new OnlinePlayerPresence();
	private final SharedHealthController sharedHealth;
	private final SharedFoodController sharedFood;
	private final GameplayTicker gameplayTicker = new GameplayTicker();
	private final HudController hudController = new HudController();
	private boolean started;

	public ServerRuntime(MinecraftServer server) {
		this.server = Objects.requireNonNull(server, "server");
		this.worldRoot = server.getWorldPath(LevelResource.ROOT);
		this.configDirectory = FabricLoader.getInstance().getConfigDir().resolve(SessionCore.MOD_ID);
		this.sharedHealth = new SharedHealthController(server);
		this.sharedFood = new SharedFoodController(server);
	}

	public void start() {
		if (started) {
			return;
		}
		assertServerThread();
		reconcileOnlinePlayers();

		try {
			configSnapshot = new ConfigLoader(configDirectory).load();
		} catch (ConfigLoadException invalidConfig) {
			startupDiagnostic = "Invalid configuration: " + invalidConfig.getMessage();
			started = true;
			SessionCore.LOGGER.error("SessionCore gameplay is blocked: {}", startupDiagnostic);
			return;
		}
		hudController.initialize(server, configSnapshot.presentation().useScoreboardTeams());
		minecraftEffects = new MinecraftEffects(server, pendingNoticeAcknowledgements::addLast,
				this::queueOnlineNoticeDelivery);
		JsonStateStore store = new JsonStateStore(worldRoot);
		GameServiceBootstrap.Result startup = GameServiceBootstrap.start(store, configSnapshot.gameplay(),
				minecraftEffects, new JsonlAuditSink(worldRoot), server::isSameThread);
		if (startup instanceof GameServiceBootstrap.Ready ready) {
			gameService = ready.service();
			checkpoints = new CheckpointCoordinator(gameService, configSnapshot.storage().checkpointSeconds(), System.nanoTime());
			warnIfEmptyServerMayPause(ready.service().state().settings().tickOfflineDuos()
					|| configSnapshot.gameplay().tickOfflineDuos());
			ready.backupRevision().ifPresent(revision -> SessionCore.LOGGER.warn(
					"Valid backup state is present at revision {}; it was not restored", revision));
		} else {
			GameServiceBootstrap.Blocked blocked = (GameServiceBootstrap.Blocked) startup;
			startupDiagnostic = blocked.backupRevision()
					.map(revision -> blocked.reason() + " (valid backup revision " + revision + ")")
					.orElse(blocked.reason());
			SessionCore.LOGGER.error("SessionCore gameplay is blocked: {}", blocked.reason());
			blocked.backupRevision().ifPresent(revision -> SessionCore.LOGGER.warn(
					"Valid backup state is available at revision {}; explicit recovery is required", revision));
		}
		started = true;
		if (gameService != null) {
			hudController.reconcile(server, gameService, true);
			sharedHealth.reconcileOnlineDuos(gameService.state());
			sharedFood.reconcileOnlineDuos(gameService.state());
			reconcilePendingPartnerDeaths();
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				pendingNoticeDeliveries.add(player.getUUID());
			}
		}
		SessionCore.LOGGER.info("Server runtime started (world={}, config={})", worldRoot, configDirectory);
	}

	public ConfigSnapshot configSnapshot() {
		if (!started) {
			throw new IllegalStateException("Server runtime has not started");
		}
		return configSnapshot;
	}

	public boolean owns(MinecraftServer candidate) {
		return server == candidate;
	}

	public GameService gameService() {
		if (!started) throw new IllegalStateException("Server runtime has not started");
		if (gameService == null) throw new IllegalStateException("SessionCore gameplay is blocked: " + startupDiagnostic);
		return gameService;
	}

	public String startupDiagnostic() { return startupDiagnostic; }

	public boolean isGameplayReady() { return started && gameService != null; }

	public void tick() {
		assertServerThread();
		if (!started) return;
		try {
			reconcileOnlinePlayers();
			if (gameService != null) {
				if (!gameService.isFaulted()) {
					sharedHealth.reconcileQueuedPlayers(gameService.state());
					sharedFood.reconcileQueuedPlayers(gameService.state());
				}
				gameplayTicker.tick(gameService, onlinePlayers.snapshot()).ifPresent(this::reportTickResult);
				hudController.tick(server, gameService);
				flushQueuedNoticeDeliveries();
			}
			if (checkpoints != null) {
				GameService.CheckpointResult result = checkpoints.onTick(System.nanoTime());
				if (result.faulted()) SessionCore.LOGGER.error("SessionCore checkpoint failed: {}", result.message());
			}
		} finally {
			sharedHealth.finishServerTick();
		}
	}

	public void playerJoined(UUID playerId) {
		assertServerThread();
		onlinePlayers.playerJoined(Objects.requireNonNull(playerId, "playerId"));
		if (gameService != null) {
			hudController.reconcile(server, gameService, true);
			pendingNoticeDeliveries.add(playerId);
			reconcilePendingPartnerDeath(playerId);
			if (!gameService.isFaulted()) {
				reconcileLinkedHealth();
				sharedHealth.queueReconciliation(playerId);
				sharedFood.queueReconciliation(playerId);
			}
		}
	}

	public void playerDisconnected(UUID playerId) {
		assertServerThread();
		onlinePlayers.playerDisconnected(Objects.requireNonNull(playerId, "playerId"));
		sharedHealth.playerDisconnected(playerId);
		sharedFood.playerDisconnected(playerId);
		pendingNoticeDeliveries.remove(playerId);
		hudController.remove(playerId);
	}

	public void playerRespawned(ServerPlayer player) {
		assertServerThread();
		if (gameService != null) {
			hudController.reconcile(server, gameService, true);
			pendingNoticeDeliveries.add(player.getUUID());
			if (!gameService.isFaulted()) {
				reconcileLinkedHealth();
				sharedHealth.queueReconciliation(player.getUUID());
				sharedFood.queueReconciliation(player.getUUID());
			}
		}
	}

	public void captureHealthBeforeDamage(ServerPlayer player) {
		assertServerThread();
		if (gameService != null && !gameService.isFaulted()) {
			sharedHealth.captureBeforeDamage(player, gameService.state());
		}
	}

	public void applyObservedHealthDamage(ServerPlayer player) {
		assertServerThread();
		if (gameService != null && !gameService.isFaulted()) {
			sharedHealth.applyObservedDamage(player, gameService.state());
		}
	}

	public void applyObservedHealing(ServerPlayer player, float healthBefore, float healthAfter, boolean natural) {
		assertServerThread();
		if (gameService != null && !gameService.isFaulted()) {
			boolean regenerationSuppressed = sharedHealth.applyObservedHealing(player, healthBefore, healthAfter,
					natural, gameService.state());
			if (regenerationSuppressed) sharedFood.suppressNaturalRegenerationExhaustion(player);
		}
	}

	public void beforePlayerFoodTick(ServerPlayer player) {
		assertServerThread();
		if (gameService != null && !gameService.isFaulted()) sharedFood.beforePlayerTick(player, gameService.state());
	}

	public void afterPlayerFoodTick(ServerPlayer player) {
		assertServerThread();
		if (gameService != null && !gameService.isFaulted()) sharedFood.afterPlayerTick(player, gameService.state());
	}

	public void afterFoodConsumed(ServerPlayer player) {
		assertServerThread();
		if (gameService != null && !gameService.isFaulted()) sharedFood.afterFoodConsumed(player, gameService.state());
	}

	public void reconcileLinkedHealth() {
		assertServerThread();
		if (gameService != null && !gameService.isFaulted()) {
			sharedHealth.reconcileOnlineDuos(gameService.state());
			sharedFood.reconcileOnlineDuos(gameService.state());
		}
	}

	public void resetLinkedVitalRuntimeState() {
		assertServerThread();
		sharedHealth.resetTransientState();
		sharedFood.clear();
	}

	public void playerDied(ServerPlayer player, DamageSource damageSource) {
		assertServerThread();
		Objects.requireNonNull(player, "player");
		Objects.requireNonNull(damageSource, "damageSource");
		if (minecraftEffects != null && minecraftEffects.suppressSyntheticDeath(player.getUUID())) {
			SessionCore.LOGGER.info("Suppressed SessionCore-induced death callback for player {}", player.getUUID());
			return;
		}
		if (gameService == null) return;
		DeathObservationNormalizer.NormalizedDeath normalized = DeathObservationNormalizer.normalize(damageSource);
		Set<UUID> connected = server.getPlayerList().getPlayers().stream().map(ServerPlayer::getUUID)
				.collect(java.util.stream.Collectors.toUnmodifiableSet());
		GameAction.PlayerDied action = new GameAction.PlayerDied(UUID.randomUUID(), player.getUUID(),
				normalized.cause(), normalized.creditedPlayerId(), GameAction.DeathOrigin.NATURAL, connected);
		GameService.ActionResult result = gameService.execute(action,
				new com.decalf.sessioncore.domain.DecisionContext(configSnapshot.gameplay()), null);
		flushNoticeAcknowledgements();
		if (result.runtimeFaulted()) {
			unresolvedDeathDiagnostic = "event=" + action.eventId() + " victim=" + player.getUUID()
					+ (result.pendingCandidate().isPresent()
							? " reason=critical-save-failed; retained candidate revision="
									+ result.pendingCandidate().orElseThrow().revision()
							: " reason=runtime-already-faulted; death was not applied");
			lastDeathEffectOutcome = "not run: storage fault";
			SessionCore.LOGGER.error("Natural death {} for {} was not settled because SessionCore is faulted: {}",
				action.eventId(), player.getUUID(), result.message());
			return;
		}
		if (result.committed()) {
			reconcilePendingPartnerDeaths();
			String hudOutcome;
			try {
				hudController.reconcile(server, gameService, true);
				hudOutcome = null;
			} catch (RuntimeException hudFailure) {
				hudOutcome = "HUD reconciliation failed: " + hudFailure.getClass().getSimpleName();
				SessionCore.LOGGER.error("Committed death event {} but HUD reconciliation failed", action.eventId(), hudFailure);
			}
			lastDeathEffectOutcome = result.warning().map(warning -> "committed with post-commit warning: " + warning)
					.orElse("committed; post-commit processing completed");
			if (hudOutcome != null) lastDeathEffectOutcome += "; " + hudOutcome;
			result.warning().ifPresent(warning -> SessionCore.LOGGER.warn(
					"Committed death event {} with post-commit warning: {}", action.eventId(), warning));
		} else if (result.pendingCandidate().isPresent()) {
			unresolvedDeathDiagnostic = "event=" + action.eventId() + " victim=" + player.getUUID()
					+ " reason=critical-save-failed; retained candidate revision="
					+ result.pendingCandidate().orElseThrow().revision();
			lastDeathEffectOutcome = "not run: critical save failed; retry-save required";
		} else if (result.outcome() == com.decalf.sessioncore.domain.Transition.Outcome.REJECTED) {
			SessionCore.LOGGER.warn("Rejected natural death event {}: {}", action.eventId(), result.message());
		}
	}

	private void reconcilePendingPartnerDeaths() {
		assertServerThread();
		if (gameService == null || gameService.isFaulted() || minecraftEffects == null) return;
		for (PendingPartnerDeath marker : java.util.List.copyOf(gameService.state().pendingPartnerDeaths().values())) {
			if (server.getPlayerList().getPlayer(marker.targetId()) != null) reconcilePendingPartnerDeath(marker.targetId());
		}
	}

	private void reconcilePendingPartnerDeath(UUID targetId) {
		assertServerThread();
		if (gameService == null || gameService.isFaulted() || minecraftEffects == null) return;
		PendingPartnerDeath marker = gameService.state().pendingPartnerDeaths().get(targetId);
		if (marker == null) return;
		try {
			if (!minecraftEffects.reconcilePendingPartnerDeath(marker, gameService.state())) return;
			GameService.ActionResult result = gameService.execute(new GameAction.ReconcilePartnerDeath(targetId, marker.eventId()),
					new com.decalf.sessioncore.domain.DecisionContext(configSnapshot.gameplay()), null);
			if (result.runtimeFaulted()) {
				SessionCore.LOGGER.error("Partner-death marker {} remains pending because reconciliation save failed: {}",
						marker.eventId(), result.message());
			}
		} catch (RuntimeException failure) {
			SessionCore.LOGGER.error("Could not reconcile pending partner death {} for {}", marker.eventId(), targetId, failure);
		}
	}

	public String lastDeathEffectOutcome() { return lastDeathEffectOutcome; }

	public String unresolvedDeathDiagnostic() { return unresolvedDeathDiagnostic; }

	public void reconcileAfterSaveRetry() {
		assertServerThread();
		if (gameService == null || gameService.isFaulted()) return;
		try {
			hudController.reconcile(server, gameService, true);
		} catch (RuntimeException hudFailure) {
			lastDeathEffectOutcome = "save recovered; HUD reconciliation failed: "
					+ hudFailure.getClass().getSimpleName();
			SessionCore.LOGGER.error("Save retry confirmed, but HUD reconciliation failed", hudFailure);
		}
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			pendingNoticeDeliveries.add(player.getUUID());
		}
		reconcilePendingPartnerDeaths();
		reconcileLinkedHealth();
		if (gameService.lastCriticalAction().map(last -> last.action() instanceof GameAction.PlayerDied).orElse(false)) {
			if (lastDeathEffectOutcome.startsWith("none")) {
				lastDeathEffectOutcome = "recovered; HUD/notices queued; pending partner-death markers reconciled idempotently";
			} else {
				lastDeathEffectOutcome += "; notices queued; pending partner-death markers reconciled idempotently";
			}
		}
	}

	private void flushNoticeAcknowledgements() {
		assertServerThread();
		if (gameService == null) return;
		while (!pendingNoticeAcknowledgements.isEmpty()) {
			GameAction.AcknowledgeNotices acknowledge = pendingNoticeAcknowledgements.removeFirst();
			GameService.ActionResult result = gameService.execute(acknowledge,
					new com.decalf.sessioncore.domain.DecisionContext(configSnapshot.gameplay()), null);
			if (result.runtimeFaulted() || result.outcome() == com.decalf.sessioncore.domain.Transition.Outcome.REJECTED) {
				SessionCore.LOGGER.warn("Notice acknowledgment for {} was not applied; it may be delivered again: {}",
						acknowledge.playerId(), result.message());
			}
		}
	}

	private void flushQueuedNoticeDeliveries() {
		assertServerThread();
		if (gameService == null || minecraftEffects == null || pendingNoticeDeliveries.isEmpty()) return;
		boolean deliveredToOnlinePlayer = false;
		for (UUID recipientId : Set.copyOf(pendingNoticeDeliveries)) {
			ServerPlayer player = server.getPlayerList().getPlayer(recipientId);
			if (player == null) continue;
			pendingNoticeDeliveries.remove(recipientId);
			minecraftEffects.deliverBacklog(player, gameService.state());
			deliveredToOnlinePlayer = true;
		}
		if (deliveredToOnlinePlayer) flushNoticeAcknowledgements();
	}

	private void queueOnlineNoticeDelivery(UUID playerId) {
		if (server.getPlayerList().getPlayer(playerId) != null) pendingNoticeDeliveries.add(playerId);
	}

	public void reconcileHud() {
		assertServerThread();
		if (gameService != null) hudController.reconcile(server, gameService, true);
	}

	Set<UUID> onlinePlayers() {
		assertServerThread();
		return onlinePlayers.snapshot();
	}

	private void reportTickResult(GameService.ActionResult result) {
		if (result.runtimeFaulted()) {
			SessionCore.LOGGER.error("SessionCore clock tick faulted: {}", result.message());
		} else if (result.warning().isPresent()) {
			SessionCore.LOGGER.warn("SessionCore clock effect/audit warning: {}", result.warning().orElseThrow());
		}
	}

	private void reconcileOnlinePlayers() {
		onlinePlayers.reconcile(server.getPlayerList().getPlayers().stream().map(ServerPlayer::getUUID).toList());
	}

	private void warnIfEmptyServerMayPause(boolean offlineTickingRequired) {
		if (offlineTickingRequired && server instanceof DedicatedServer dedicatedServer
				&& dedicatedServer.pauseWhenEmptySeconds() != -1) {
			SessionCore.LOGGER.warn(
					"tickOfflineDuos is enabled, but pause-when-empty-seconds={} may stop server ticks while empty; set it to -1 to keep offline clocks advancing",
					dedicatedServer.pauseWhenEmptySeconds()
			);
		}
	}

	private void assertServerThread() {
		if (!server.isSameThread()) throw new IllegalStateException("ServerRuntime must be accessed on the server thread");
	}

	public MinecraftServer server() {
		return server;
	}

	@Override
	public void close() {
		if (!started) {
			return;
		}
		assertServerThread();
		hudController.clearAll(server);

		started = false;
		if (checkpoints != null) {
			GameService.CheckpointResult result = checkpoints.shutdown();
			if (result.faulted()) SessionCore.LOGGER.error("SessionCore shutdown save failed: {}", result.message());
		}
		configSnapshot = null;
		gameService = null;
		minecraftEffects = null;
		pendingNoticeAcknowledgements.clear();
		pendingNoticeDeliveries.clear();
		sharedHealth.clear();
		sharedFood.clear();
		checkpoints = null;
		startupDiagnostic = null;
		lastDeathEffectOutcome = "none";
		unresolvedDeathDiagnostic = null;
		onlinePlayers.reconcile(Set.of());
		SessionCore.LOGGER.info("Server runtime stopped (world={})", worldRoot);
	}
}
