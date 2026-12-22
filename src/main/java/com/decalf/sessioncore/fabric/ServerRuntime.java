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
import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.GameAction;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.PendingPartnerDeath;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.task.TaskAssignment;
import com.decalf.sessioncore.domain.task.TriggerSpec;
import com.decalf.sessioncore.fabric.network.PresentationSoundSender;
import com.decalf.sessioncore.persistence.JsonStateStore;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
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
	private final java.util.LinkedHashMap<UUID, TaskProjectionRequest> pendingTaskProjections = new java.util.LinkedHashMap<>();
	private final java.util.Map<UUID, Long> taskProjectionRetryAt = new java.util.HashMap<>();
	private final Set<PendingBookPrompt> pendingBookPrompts = new java.util.HashSet<>();
	private CheckpointCoordinator checkpoints;
	private TaskBookDeliveryService taskBookDeliveryService;
	private TaskPresentationCoordinator taskPresentationCoordinator;
	private RoleRevealCoordinator roleRevealCoordinator;
	private PresentationSoundSender presentationSoundSender;
	private KeepInventoryPolicy keepInventoryPolicy;
	private String startupDiagnostic;
	private String lastDeathEffectOutcome = "none";
	private String unresolvedDeathDiagnostic;
	private final OnlinePlayerPresence onlinePlayers = new OnlinePlayerPresence();
	private final SharedHealthController sharedHealth;
	private final SharedFoodController sharedFood;
	private final GameplayTicker gameplayTicker = new GameplayTicker();
	private final HudController hudController = new HudController();
	private boolean started;
	private int gameplayTicksUntilBiomeSample;
	private long serverTick;
	private String taskBookDiagnostic = "no pending task books";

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
		keepInventoryPolicy = new KeepInventoryPolicy(server);

		try {
			Set<String> knownBiomeKeys = server.registryAccess().lookupOrThrow(Registries.BIOME)
					.listElementIds().map(key -> key.identifier().toString())
					.collect(java.util.stream.Collectors.toUnmodifiableSet());
			configSnapshot = new ConfigLoader(configDirectory, knownBiomeKeys).load();
		} catch (ConfigLoadException invalidConfig) {
			startupDiagnostic = "Invalid configuration: " + invalidConfig.getMessage();
			started = true;
			SessionCore.LOGGER.error("SessionCore gameplay is blocked: {}", startupDiagnostic);
			return;
		}
		hudController.initialize(server, configSnapshot.presentation());
		taskBookDeliveryService = new TaskBookDeliveryService();
		taskPresentationCoordinator = new TaskPresentationCoordinator(server,
				new com.decalf.sessioncore.fabric.network.TaskPresentationSender(server));
		presentationSoundSender = new PresentationSoundSender(server);
		roleRevealCoordinator = new RoleRevealCoordinator(server, presentationSoundSender);
		minecraftEffects = new MinecraftEffects(server, pendingNoticeAcknowledgements::addLast,
				this::queueOnlineNoticeDelivery, this::queueTaskProjection,
				() -> keepInventoryPolicy.enforce("before soulmate death"), taskPresentationCoordinator::observeCommitted,
				assignment -> roleRevealCoordinator.begin(assignment, serverTick), roleRevealCoordinator::cancel);
		JsonStateStore store = new JsonStateStore(worldRoot);
		GameServiceBootstrap.Result startup = GameServiceBootstrap.start(store, configSnapshot.gameplay(),
				minecraftEffects, new JsonlAuditSink(worldRoot), server::isSameThread);
		if (startup instanceof GameServiceBootstrap.Ready ready) {
			gameService = ready.service();
			keepInventoryPolicy.enforce("server startup after successful state bootstrap");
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
			if (keepInventoryPolicy.enforce("before pending partner-death reconciliation")) {
				reconcilePendingPartnerDeaths();
			}
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				minecraftEffects.reconcileEliminationMode(player, gameService.state());
				pendingNoticeDeliveries.add(player.getUUID());
				queueTaskReconciliation(player.getUUID());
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

	public Path configDirectory() { return configDirectory; }

	public ConfigReloadResult reloadConfiguration() {
		assertServerThread();
		if (!isGameplayReady()) return new ConfigReloadResult(false, "SessionCore runtime is not ready", false, false);
		if (gameService.isFaulted()) return new ConfigReloadResult(false, "SessionCore runtime is faulted; retry or recover the save first", false, false);
		try {
			Set<String> knownBiomeKeys = server.registryAccess().lookupOrThrow(Registries.BIOME)
					.listElementIds().map(key -> key.identifier().toString())
					.collect(java.util.stream.Collectors.toUnmodifiableSet());
			ConfigSnapshot candidate = new ConfigLoader(configDirectory, knownBiomeKeys).load();
			ConfigSnapshot previous = configSnapshot;
			boolean gameplayChanged = !previous.gameplay().equals(candidate.gameplay());
			boolean presentationChanged = !previous.presentation().equals(candidate.presentation());
			boolean storageChanged = !previous.storage().equals(candidate.storage());
			boolean catalogChanged = !previous.taskCatalog().equals(candidate.taskCatalog());
			CheckpointCoordinator replacementCheckpoints = new CheckpointCoordinator(gameService,
					candidate.storage().checkpointSeconds(), System.nanoTime());
			if (presentationChanged) {
				hudController.configure(server, candidate.presentation());
				hudController.reconcile(server, gameService, true);
			}
			configSnapshot = candidate;
			checkpoints = replacementCheckpoints;
			return new ConfigReloadResult(true, "Configuration reloaded", gameplayChanged, catalogChanged,
					presentationChanged, storageChanged);
		} catch (ConfigLoadException invalid) {
			return new ConfigReloadResult(false, invalid.getMessage(), false, false);
		} catch (RuntimeException failure) {
			SessionCore.LOGGER.error("Could not apply reloaded SessionCore configuration", failure);
			return new ConfigReloadResult(false, "Could not apply configuration (" + failure.getClass().getSimpleName() + ")",
					false, false);
		}
	}

	public record ConfigReloadResult(boolean applied, String message, boolean gameplayChanged, boolean catalogChanged,
			boolean presentationChanged, boolean storageChanged) {
		public ConfigReloadResult(boolean applied, String message, boolean gameplayChanged, boolean catalogChanged) {
			this(applied, message, gameplayChanged, catalogChanged, false, false);
		}
	}

	public void tick() {
		assertServerThread();
		if (!started) return;
		try {
			serverTick++;
			if (gameService != null && serverTick % 20 == 0 && keepInventoryPolicy != null
					&& keepInventoryPolicy.enforce("periodic policy check")) {
				reconcilePendingPartnerDeaths();
			}
			reconcileOnlinePlayers();
			if (gameService != null) {
				if (!gameService.isFaulted()) {
					sharedHealth.reconcileQueuedPlayers(gameService.state());
					sharedFood.reconcileQueuedPlayers(gameService.state());
				}
				gameplayTicker.tick(gameService, onlinePlayers.snapshot()).ifPresent(result -> {
					reportTickResult(result);
					if (result.outcome() == com.decalf.sessioncore.domain.Transition.Outcome.ACCEPTED
							&& !result.runtimeFaulted()) {
						gameplayTicksUntilBiomeSample++;
						if (gameplayTicksUntilBiomeSample == 100) {
							gameplayTicksUntilBiomeSample = 0;
							sampleBiomeTasks();
						}
					}
				});
				hudController.tick(server, gameService);
				flushQueuedNoticeDeliveries();
				flushQueuedTaskProjections();
				if (taskPresentationCoordinator != null) {
					for (TaskPresentationCoordinator.BookRelease release : taskPresentationCoordinator.tick(serverTick)) {
						queuePostAnimationBook(release.playerId(), release.assignmentId(), release.committedRevision());
					}
				}
				if (roleRevealCoordinator != null) roleRevealCoordinator.tick(serverTick);
			}
			if (checkpoints != null) {
				GameService.CheckpointResult result = checkpoints.onTick(System.nanoTime());
				if (result.faulted()) SessionCore.LOGGER.error("SessionCore checkpoint failed: {}", result.message());
			}
		} finally {
			sharedHealth.finishServerTick();
		}
	}

	private void sampleBiomeTasks() {
		if (gameService == null || gameService.isFaulted() || gameService.state().phase() != SessionPhase.ACTIVE) return;
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (gameService.isFaulted()) return;
			var state = gameService.state();
			var duo = state.findDuoByPlayer(player.getUUID()).filter(candidate -> candidate.remainingTicks() > 0).orElse(null);
			if (duo == null) continue;
			TaskAssignment assignment = state.taskAssignmentsByDuo().get(duo.id());
			if (assignment == null || assignment.sessionNumber() != state.sessionNumber()
					|| assignment.status() != com.decalf.sessioncore.domain.task.TaskStatus.PENDING
					|| !(assignment.definition().trigger() instanceof TriggerSpec.VisitBiome visitBiome)) continue;
			String biomeKey = player.level().getBiome(player.blockPosition()).unwrapKey()
					.map(key -> key.identifier().toString()).orElse(null);
			if (biomeKey == null || !visitBiome.biomeKeys().contains(biomeKey)) continue;
			GameService.ActionResult result = gameService.execute(new GameAction.BiomeObserved(player.getUUID(), biomeKey),
					new com.decalf.sessioncore.domain.DecisionContext(configSnapshot.gameplay()), null);
			if (result.runtimeFaulted()) {
				SessionCore.LOGGER.error("Biome task settlement failed for assignment {}: {}", assignment.id(), result.message());
				return;
			}
		}
	}

	public void playerJoined(UUID playerId) {
		assertServerThread();
		onlinePlayers.playerJoined(Objects.requireNonNull(playerId, "playerId"));
		if (gameService != null) {
			hudController.reconcile(server, gameService, true);
			if (minecraftEffects != null && !gameService.isFaulted()) {
				ServerPlayer player = server.getPlayerList().getPlayer(playerId);
				if (player != null) minecraftEffects.reconcileEliminationMode(player, gameService.state());
			}
			pendingNoticeDeliveries.add(playerId);
			queueTaskReconciliation(playerId);
			if (keepInventoryPolicy.enforce("player join")) reconcilePendingPartnerDeath(playerId);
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
		if (presentationSoundSender != null) presentationSoundSender.playerDisconnected(playerId);
		pendingNoticeDeliveries.remove(playerId);
		pendingTaskProjections.remove(playerId);
		taskProjectionRetryAt.remove(playerId);
		pendingBookPrompts.removeIf(prompt -> prompt.playerId().equals(playerId));
		if (taskPresentationCoordinator != null) taskPresentationCoordinator.playerDisconnected(playerId);
		if (roleRevealCoordinator != null) roleRevealCoordinator.playerDisconnected(playerId);
		hudController.remove(playerId);
	}

	public void playerRespawned(ServerPlayer player) {
		assertServerThread();
		if (gameService != null) {
			hudController.reconcile(server, gameService, true);
			if (!gameService.isFaulted() && minecraftEffects != null)
				minecraftEffects.reconcileEliminationMode(player, gameService.state());
			pendingNoticeDeliveries.add(player.getUUID());
			queueTaskReconciliation(player.getUUID());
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

	public void applyObservedHealthDamage(ServerPlayer player, DamageSource source) {
		assertServerThread();
		if (gameService != null && !gameService.isFaulted()) {
			sharedHealth.applyObservedDamage(player, source, gameService.state());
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

	public void initializeNewDuoHealth(GameState before, GameState after) {
		assertServerThread();
		if (gameService == null || gameService.isFaulted()) return;
		for (Duo duo : after.duos().values()) {
			if (!before.duos().containsKey(duo.id())) sharedHealth.initializeDuoHealth(duo);
		}
	}

	public void resetLinkedVitalRuntimeState() {
		assertServerThread();
		sharedHealth.resetTransientState();
		sharedFood.clear();
		if (gameService != null && !gameService.isFaulted()) {
			sharedHealth.reconcileOnlineDuos(gameService.state());
		}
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
		if (keepInventoryPolicy != null) keepInventoryPolicy.enforce("before death settlement");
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
		pendingTaskProjections.clear();
		taskProjectionRetryAt.clear();
		pendingBookPrompts.clear();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) queueTaskReconciliation(player.getUUID());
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

	private void queueTaskProjection(TaskProjectionRequest request) {
		assertServerThread();
		if (server.getPlayerList().getPlayer(request.playerId()) == null) return;
		TaskProjectionRequest current = pendingTaskProjections.get(request.playerId());
		boolean newerAssignmentSupersedesDistribution = current != null && current.isPostAnimationBook()
				&& request.isLiveAssignment() && !request.assignmentId().equals(current.assignmentId())
				&& request.committedRevision() >= current.committedRevision();
		if (current == null || newerAssignmentSupersedesDistribution
				|| projectionPriority(request) > projectionPriority(current)
				|| projectionPriority(request) == projectionPriority(current)
				&& request.isLiveAssignment() && request.committedRevision() >= current.committedRevision()
				|| projectionPriority(request) == projectionPriority(current) && request.isPostAnimationBook()) {
			pendingTaskProjections.put(request.playerId(), request);
			taskProjectionRetryAt.put(request.playerId(), serverTick);
		}
	}

	private static int projectionPriority(TaskProjectionRequest request) {
		if (request.isPostAnimationBook()) return 2;
		return request.isLiveAssignment() ? 1 : 0;
	}

	private void queueTaskReconciliation(UUID playerId) {
		TaskProjectionRequest request = TaskProjectionRequest.reconcile(playerId);
		TaskProjectionRequest current = pendingTaskProjections.get(playerId);
		if (current == null || !current.isLiveAssignment() && !current.isPostAnimationBook()) {
			pendingTaskProjections.put(playerId, request);
			taskProjectionRetryAt.put(playerId, serverTick);
		}
	}

	private void flushQueuedTaskProjections() {
		assertServerThread();
		if (gameService == null || taskBookDeliveryService == null || gameService.isFaulted()
				|| pendingTaskProjections.isEmpty()) return;
		for (TaskProjectionRequest request : java.util.List.copyOf(pendingTaskProjections.values())) {
			if (taskProjectionRetryAt.getOrDefault(request.playerId(), serverTick) > serverTick) continue;
			ServerPlayer player = server.getPlayerList().getPlayer(request.playerId());
			if (player == null) {
				pendingTaskProjections.remove(request.playerId());
				taskProjectionRetryAt.remove(request.playerId());
				continue;
			}
			TaskBookDeliveryService.Result result;
			try {
				result = request.isPostAnimationBook()
						? taskBookDeliveryService.reconcile(player, gameService.state())
						: taskBookDeliveryService.reconcileExisting(player, gameService.state());
			} catch (RuntimeException failure) {
				result = TaskBookDeliveryService.Result.retry(null, failure.getClass().getSimpleName());
			}
			if (result.status() == TaskBookDeliveryService.Status.NOT_DISTRIBUTED) {
				pendingTaskProjections.remove(request.playerId());
				taskProjectionRetryAt.remove(request.playerId());
				pendingBookPrompts.removeIf(prompt -> prompt.playerId().equals(request.playerId()));
			} else if (result.status() == TaskBookDeliveryService.Status.READY) {
				pendingTaskProjections.remove(request.playerId());
				taskProjectionRetryAt.remove(request.playerId());
				pendingBookPrompts.removeIf(prompt -> prompt.playerId().equals(request.playerId()));
			} else {
				taskProjectionRetryAt.put(request.playerId(), serverTick + 20);
				taskBookDiagnostic = "task book reconciliation pending for " + request.playerId() + ": " + result.reason();
				if (result.status() == TaskBookDeliveryService.Status.PENDING_SPACE && result.assignmentId() != null
						&& pendingBookPrompts.add(new PendingBookPrompt(request.playerId(), result.assignmentId()))) {
					try {
						player.connection.send(new ClientboundSystemChatPacket(Component.literal(
								"SessionCore | Your task book is waiting for an inventory slot."), false));
					} catch (RuntimeException promptFailure) {
						taskBookDiagnostic = "task book remains pending; private prompt failed ("
								+ promptFailure.getClass().getSimpleName() + ")";
					}
				}
			}
		}
		if (pendingTaskProjections.isEmpty()) taskBookDiagnostic = "no pending task books";
	}

	public boolean ensureKeepInventoryForSession(String boundary) {
		assertServerThread();
		return keepInventoryPolicy != null && keepInventoryPolicy.enforce(boundary);
	}

	public String keepInventoryDiagnostic() {
		return keepInventoryPolicy == null ? "not initialized" : keepInventoryPolicy.diagnostic();
	}

	public String taskBookDiagnostic() {
		return taskBookDiagnostic + " (pending recipients=" + pendingTaskProjections.size() + ")";
	}

	public int distributeCurrentTasks() {
		assertServerThread();
		if (gameService == null || gameService.isFaulted() || gameService.state().phase() != SessionPhase.ACTIVE
				|| taskPresentationCoordinator == null) return -1;
		GameState state = gameService.state();
		int queued = 0;
		for (Duo duo : state.duos().values()) {
			com.decalf.sessioncore.domain.task.TaskAssignment assignment = state.taskAssignmentsByDuo().get(duo.id());
			if (assignment == null || assignment.sessionNumber() != state.sessionNumber()
					|| assignment.status() == com.decalf.sessioncore.domain.task.TaskStatus.VOIDED) continue;
			for (UUID playerId : java.util.List.of(duo.playerA(), duo.playerB())) {
				ServerPlayer player = server.getPlayerList().getPlayer(playerId);
				if (player == null) continue;
				boolean animationScheduled = taskPresentationCoordinator.beginManualDistribution(
						player, assignment, state.revision(), serverTick);
				if (!animationScheduled) {
					queueTaskProjection(TaskProjectionRequest.postAnimationBook(playerId, assignment.id(), duo.id(),
							assignment.sessionNumber(), state.revision()));
				}
				queued++;
			}
		}
		return queued;
	}

	private void queuePostAnimationBook(UUID playerId, UUID assignmentId, long committedRevision) {
		GameState state = gameService.state();
		Duo duo = state.findDuoByPlayer(playerId).orElse(null);
		if (duo == null) return;
		TaskAssignment assignment = state.taskAssignmentsByDuo().get(duo.id());
		if (assignment == null || !assignment.id().equals(assignmentId)) return;
		queueTaskProjection(TaskProjectionRequest.postAnimationBook(playerId, assignmentId, duo.id(),
				assignment.sessionNumber(), Math.max(committedRevision, state.revision())));
	}

	public com.decalf.sessioncore.fabric.network.TaskPresentationSender.SendResult sendTestAnimation(ServerPlayer player) {
		assertServerThread();
		if (taskPresentationCoordinator == null || gameService == null || gameService.isFaulted()) {
			return com.decalf.sessioncore.fabric.network.TaskPresentationSender.SendResult.NOT_CONNECTED;
		}
		return taskPresentationCoordinator.sendTestAnimation(player);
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
		pendingTaskProjections.clear();
		taskProjectionRetryAt.clear();
		pendingBookPrompts.clear();
		if (taskPresentationCoordinator != null) taskPresentationCoordinator.clear();
		taskPresentationCoordinator = null;
		if (roleRevealCoordinator != null) roleRevealCoordinator.clear();
		roleRevealCoordinator = null;
		if (presentationSoundSender != null) presentationSoundSender.clear();
		presentationSoundSender = null;
		taskBookDeliveryService = null;
		keepInventoryPolicy = null;
		sharedHealth.clear();
		sharedFood.clear();
		checkpoints = null;
		startupDiagnostic = null;
		lastDeathEffectOutcome = "none";
		unresolvedDeathDiagnostic = null;
		serverTick = 0;
		taskBookDiagnostic = "no pending task books";
		onlinePlayers.reconcile(Set.of());
		SessionCore.LOGGER.info("Server runtime stopped (world={})", worldRoot);
	}

	private record PendingBookPrompt(UUID playerId, UUID assignmentId) { }
}
