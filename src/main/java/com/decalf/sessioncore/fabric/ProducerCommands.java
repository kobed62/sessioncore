package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.application.GameService;
import com.decalf.sessioncore.domain.DecisionContext;
import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.GameAction;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.SessionSettings;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.RoleAssignment;
import com.decalf.sessioncore.domain.task.TaskAssignment;
import com.decalf.sessioncore.domain.task.TaskOutcome;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.commands.suggestions.ServerOnlyCustomSuggestion;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.permissions.PermissionCheck;

import java.util.Objects;
import java.util.UUID;
import java.util.OptionalLong;
import java.util.function.Supplier;

/** Brigadier adapters. Authorization, resolution and feedback live here; gameplay decisions stay in the application/domain. */
final class ProducerCommands {
	private final Supplier<ServerRuntime> runtimeSupplier;

	ProducerCommands(Supplier<ServerRuntime> runtimeSupplier) {
		this.runtimeSupplier = Objects.requireNonNull(runtimeSupplier, "runtimeSupplier");
	}

	void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("session")
				.requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
				.then(Commands.literal("status").executes(context -> status(context.getSource())))
				.then(Commands.literal("start").executes(context -> action(context.getSource(), new GameAction.StartSession())))
				.then(Commands.literal("pause").executes(context -> action(context.getSource(), new GameAction.PauseSession())))
				.then(Commands.literal("resume").executes(context -> action(context.getSource(), new GameAction.ResumeSession())))
				.then(Commands.literal("end").executes(context -> action(context.getSource(), new GameAction.EndSession())))
				.then(Commands.literal("reset").executes(context -> action(context.getSource(), new GameAction.ResetSessionCore())))
				.then(Commands.literal("reload").executes(context -> reload(context.getSource())))
				.then(Commands.literal("retry-save").executes(context -> retry(context.getSource()))));
		dispatcher.register(Commands.literal("role")
				.then(Commands.literal("current").executes(context -> currentRole(context.getSource())))
				.then(Commands.literal("distribute").requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
						.executes(context -> distributeRoles(context.getSource())))
				.then(Commands.literal("clear").requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
						.executes(context -> clearRole(context.getSource()))));
		dispatcher.register(Commands.literal("task")
				.then(Commands.literal("current").executes(context -> currentTask(context.getSource())))
				.then(Commands.literal("assign").requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
						.then(Commands.argument("duo", StringArgument.word()).suggests(suggestDuos())
								.executes(context -> assignTask(context.getSource(), StringArgument.getString(context, "duo")))))
				.then(Commands.literal("distribute")
						.requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
						.executes(context -> distributeTasks(context.getSource())))
				.then(Commands.literal("reroll").requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
						.then(Commands.argument("duo", StringArgument.word()).suggests(suggestDuos())
								.executes(context -> rerollTask(context.getSource(), StringArgument.getString(context, "duo")))))
				.then(Commands.literal("test-animation")
						.requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
						.then(Commands.argument("player", EntityArgument.player())
								.executes(context -> testTaskAnimation(context.getSource(),
										EntityArgument.getPlayer(context, "player")))))
				.then(Commands.literal("complete").requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
						.then(Commands.argument("duo", StringArgument.word()).suggests(suggestDuos())
								.executes(context -> settleTask(context.getSource(), StringArgument.getString(context, "duo"), TaskOutcome.COMPLETE))))
				.then(Commands.literal("fail").requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
						.then(Commands.argument("duo", StringArgument.word()).suggests(suggestDuos())
								.executes(context -> settleTask(context.getSource(), StringArgument.getString(context, "duo"), TaskOutcome.FAILED)))));

		dispatcher.register(Commands.literal("duo")
				.requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
				.then(Commands.literal("pair")
						.then(Commands.argument("playerA", EntityArgument.player())
								.then(Commands.argument("playerB", EntityArgument.player())
										.executes(context -> pair(context.getSource(),
												EntityArgument.getPlayer(context, "playerA"),
												EntityArgument.getPlayer(context, "playerB"), null))
						.then(Commands.argument("seconds", IntegerArgument.integer(0))
											.executes(context -> pair(context.getSource(),
													EntityArgument.getPlayer(context, "playerA"),
													EntityArgument.getPlayer(context, "playerB"),
													(long) IntegerArgument.getInteger(context, "seconds"))))))));
		dispatcher.register(Commands.literal("duo")
				.requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
				.then(Commands.literal("unpair")
						.then(Commands.argument("player", StringArgument.word())
								.executes(context -> unpair(context.getSource(), StringArgument.getString(context, "player")))))
				.then(Commands.literal("time")
						.then(Commands.argument("player", StringArgument.word())
								.then(Commands.literal("add").then(Commands.argument("seconds", IntegerArgument.integer(0))
										.executes(context -> adjustTime(context.getSource(), StringArgument.getString(context, "player"),
												GameAction.TimeOperation.ADD, IntegerArgument.getInteger(context, "seconds")))))
								.then(Commands.literal("set").then(Commands.argument("seconds", IntegerArgument.integer(0))
										.executes(context -> adjustTime(context.getSource(), StringArgument.getString(context, "player"),
												GameAction.TimeOperation.SET, IntegerArgument.getInteger(context, "seconds")))))
								.then(Commands.literal("sub").then(Commands.argument("seconds", IntegerArgument.integer(0))
										.executes(context -> adjustTime(context.getSource(), StringArgument.getString(context, "player"),
												GameAction.TimeOperation.SUBTRACT, IntegerArgument.getInteger(context, "seconds"))))))));
		dispatcher.register(Commands.literal("duo")
				.requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
				.then(Commands.literal("pair-random")
						.executes(context -> autoPair(context.getSource(), null))
						.then(Commands.argument("seconds", IntegerArgument.integer(0))
								.executes(context -> autoPair(context.getSource(),
										(long) IntegerArgument.getInteger(context, "seconds"))))));
		dispatcher.register(Commands.literal("duo")
				.requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
				.then(Commands.literal("pair-test-roster")
						.then(Commands.argument("offlinePlayers", IntegerArgument.integer(2, 5))
								.executes(context -> pairTestRoster(context.getSource(),
										IntegerArgument.getInteger(context, "offlinePlayers"), null))
								.then(Commands.argument("seconds", IntegerArgument.integer(0))
										.executes(context -> pairTestRoster(context.getSource(),
												IntegerArgument.getInteger(context, "offlinePlayers"),
												(long) IntegerArgument.getInteger(context, "seconds")))))));
	}

	private int pairTestRoster(CommandSourceStack source, int offlinePlayers, Long seconds) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		GameState state = runtime.gameService().state();
		SessionSettings pairingSettings = state.phase() == SessionPhase.IDLE || state.phase() == SessionPhase.ENDED
				? runtime.configSnapshot().gameplay() : state.settings();
		java.util.OptionalLong balance = java.util.OptionalLong.empty();
		if (seconds != null) {
			if (seconds > pairingSettings.maximumBalanceTicks() / SessionSettings.TICKS_PER_SECOND)
				return failure(source, "Initial seconds cannot exceed the configured maximum balance");
			balance = java.util.OptionalLong.of(SessionSettings.secondsToTicks(seconds));
		}
		if (state.phase() != SessionPhase.IDLE && seconds == null)
			return failure(source, "Test pairing after Session 0 requires an explicit balance");
		java.util.Set<UUID> offlineIds = new java.util.LinkedHashSet<>();
		for (int index = 5; index < 5 + offlinePlayers; index++) {
			String name = "Test" + String.format(java.util.Locale.ROOT, "%02d", index);
			offlineIds.add(UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
		}
		GameService.ActionResult result = runtime.gameService().execute(
				new GameAction.AutoPairPlayers(UUID.randomUUID(), offlineIds, balance),
				new DecisionContext(runtime.configSnapshot().gameplay()), actorId(source));
		if (result.committed()) runtime.reconcileLinkedHealth();
		return reportCommittedAction(source, result);
	}

	private int autoPair(CommandSourceStack source, Long seconds) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		GameState state = runtime.gameService().state();
		SessionSettings pairingSettings = state.phase() == SessionPhase.IDLE || state.phase() == SessionPhase.ENDED
				? runtime.configSnapshot().gameplay() : state.settings();
		java.util.OptionalLong balance = java.util.OptionalLong.empty();
		if (seconds != null) {
			if (seconds > pairingSettings.maximumBalanceTicks() / SessionSettings.TICKS_PER_SECOND)
				return failure(source, "Initial seconds cannot exceed the configured maximum balance");
			balance = java.util.OptionalLong.of(SessionSettings.secondsToTicks(seconds));
		}
		if (state.phase() != SessionPhase.IDLE && seconds == null)
			return failure(source, "Automatic pairing after Session 0 requires an explicit balance: /duo pair-random <seconds>");
		java.util.Set<UUID> paired = state.duos().values().stream().flatMap(duo -> java.util.stream.Stream.of(duo.playerA(), duo.playerB()))
				.collect(java.util.stream.Collectors.toSet());
		java.util.Set<UUID> unpairedOnline = runtime.server().getPlayerList().getPlayers().stream()
				.map(ServerPlayer::getUUID).filter(playerId -> !paired.contains(playerId))
				.collect(java.util.stream.Collectors.toSet());
		GameService.ActionResult result = runtime.gameService().execute(
					new GameAction.AutoPairPlayers(UUID.randomUUID(), unpairedOnline, balance),
					new DecisionContext(runtime.configSnapshot().gameplay()), actorId(source));
		if (result.committed()) runtime.reconcileLinkedHealth();
		return reportCommittedAction(source, result);
	}

	private int currentTask(CommandSourceStack source) {
		ServerRuntime runtime = runtimeSupplier.get();
		if (runtime == null || !runtime.isGameplayReady()) return failure(source, "SessionCore runtime is not ready");
		if (!(source.getEntity() instanceof ServerPlayer player)) {
			return failure(source, "/task current is available to players in an assigned duo");
		}
		GameState state = runtime.gameService().state();
		if (state.phase() != SessionPhase.ACTIVE && state.phase() != SessionPhase.PAUSED) {
			return failure(source, "You have no current task");
		}
		Duo duo = state.duos().values().stream()
				.filter(candidate -> candidate.playerA().equals(player.getUUID()) || candidate.playerB().equals(player.getUUID()))
				.findFirst().orElse(null);
		TaskAssignment assignment = duo == null ? null : state.taskAssignmentsByDuo().get(duo.id());
		if (assignment == null || assignment.sessionNumber() != state.sessionNumber()) {
			return failure(source, "Your duo has no current task assignment");
		}
		return success(source, "Secret task: " + assignment.definition().title() + "\n"
				+ assignment.definition().description());
	}

	private int status(CommandSourceStack source) {
		ServerRuntime runtime = runtimeSupplier.get();
		if (runtime == null) return failure(source, "SessionCore runtime is not ready");
		if (!runtime.isGameplayReady()) {
			String diagnostic = runtime.startupDiagnostic();
			return failure(source, diagnostic == null ? "SessionCore gameplay is blocked" : "SessionCore gameplay is blocked: " + diagnostic);
		}
		GameService service = runtime.gameService();
		GameState state = service.state();
		StringBuilder message = new StringBuilder("Session ").append(state.phase())
				.append(" | revision ").append(state.revision())
				.append(" | save ").append(service.isDirty() ? "dirty" : "clean")
				.append(" | fault ").append(service.fault());
		service.pendingCandidate().ifPresent(candidate -> message.append(" | pending revision ").append(candidate.revision()));
		if ((state.phase() == SessionPhase.ACTIVE || state.phase() == SessionPhase.PAUSED)
				&& !runtime.configSnapshot().gameplay().equals(state.settings())) {
			message.append("\nGameplay config: changed rules apply next session");
		}
		message.append("\nLoaded task catalog IDs: ").append(runtime.configSnapshot().taskCatalog().definitions().stream()
				.map(definition -> definition.id()).sorted().toList())
				.append("; existing assignment snapshots are unchanged");
		service.lastCriticalAction().ifPresent(last -> message.append("\nLast critical: ")
				.append(last.action().getClass().getSimpleName()).append(" at revision ").append(last.revision()));
		message.append("\nLast death effect: ").append(runtime.lastDeathEffectOutcome());
		message.append("\nTask books: ").append(runtime.taskBookDiagnostic());
		message.append("\nInventory retention: ").append(runtime.keepInventoryDiagnostic());
		if (runtime.unresolvedDeathDiagnostic() != null) {
			message.append("\nUnresolved death: ").append(runtime.unresolvedDeathDiagnostic());
		}
		message.append("\nDuos: ");
		if (state.duos().isEmpty()) message.append("none");
		else state.duos().values().stream().sorted((left, right) -> left.id().compareTo(right.id()))
				.forEach(duo -> appendDuo(message, duo, state.settings()));
		message.append("\nTask assignments:");
		if (state.taskAssignmentsByDuo().isEmpty()) message.append(" none");
		else state.taskAssignmentsByDuo().values().stream().sorted((left, right) -> left.duoId().compareTo(right.duoId()))
				.forEach(task -> message.append("\n").append(task.duoId()).append(" assignment=").append(task.id())
						.append(" definition=").append(task.definition().id()).append(" status=").append(task.status())
						.append(" progress=").append(task.progress()));
		message.append("\nCurrent role: ");
		RoleAssignment role = state.roleAssignment();
		if (role == null) message.append("not distributed");
		else message.append("assignment=").append(role.id()).append(" boogeyman=")
				.append(displayPlayer(role.boogeymanId())).append(" society=")
				.append(role.societyMemberIds().stream().map(ProducerCommands::displayPlayer).sorted().toList())
				.append(" codeword=").append(role.societyCodeword());
		return success(source, message.toString());
	}

	private int currentRole(CommandSourceStack source) {
		ServerRuntime runtime = runtimeSupplier.get();
		if (runtime == null || !runtime.isGameplayReady()) return failure(source, "SessionCore runtime is not ready");
		if (!(source.getEntity() instanceof ServerPlayer player)) return failure(source, "/role current is available only to players");
		RoleAssignment role = runtime.gameService().state().roleAssignment();
		if (role == null || !role.participantIds().contains(player.getUUID())) return failure(source, "You have no current SessionCore role assignment");
		String codeword = role.societyMemberIds().contains(player.getUUID()) ? ". Private codeword: " + role.societyCodeword() : "";
		return success(source, "Current role (Session " + role.sessionNumber() + "): " + role.roleFor(player.getUUID()) + codeword);
	}

	private int distributeRoles(CommandSourceStack source) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		return reportCommittedAction(source, runtime.gameService().execute(
				new GameAction.DistributeRoles(UUID.randomUUID()),
				new DecisionContext(runtime.configSnapshot().gameplay()), actorId(source)));
	}

	private int clearRole(CommandSourceStack source) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		return reportCommittedAction(source, runtime.gameService().execute(new GameAction.ClearRole(),
				new DecisionContext(runtime.configSnapshot().gameplay()), actorId(source)));
	}

	private int reload(CommandSourceStack source) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		ServerRuntime.ConfigReloadResult result = runtime.reloadConfiguration();
		if (!result.applied()) return failure(source, "Configuration not changed: " + result.message());
		StringBuilder message = new StringBuilder("Configuration reloaded");
		message.append("\nGameplay rules: ").append(result.gameplayChanged() ? "next session" : "unchanged");
		message.append("\nLoaded task catalog IDs: ").append(runtime.configSnapshot().taskCatalog().definitions().stream()
				.map(definition -> definition.id()).sorted().toList());
		message.append("\nCatalog file: ").append(runtime.configDirectory().resolve("tasks.json"));
		message.append("\nTask catalog: ").append(result.catalogChanged()
				? "changed; applies to future assignments/rerolls; existing assignments keep their snapshots"
				: "unchanged; existing assignments keep their snapshots");
		message.append(" | presentation: ").append(result.presentationChanged() ? "applied" : "unchanged");
		message.append(" | checkpoint interval: ").append(result.storageChanged() ? "applied" : "unchanged");
		return success(source, message.toString());
	}

	private int assignTask(CommandSourceStack source, String target) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		UUID duoId = resolveDuo(runtime, target);
		if (duoId == null) return failure(source, "Target must be a duo UUID or an online member name");
		GameService.ActionResult result = runtime.gameService().execute(new GameAction.AssignTask(duoId, UUID.randomUUID()),
				new DecisionContext(runtime.configSnapshot().gameplay(), runtime.configSnapshot().taskCatalog()), actorId(source));
		return reportCommittedAction(source, result);
	}

	private int distributeTasks(CommandSourceStack source) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		int recipients = runtime.distributeCurrentTasks();
		if (recipients < 0) return failure(source, "Secret tasks can only be distributed during an active session");
		if (recipients == 0) return failure(source, "No online players have a current secret task");
		return success(source, "Queued private secret task distribution for " + recipients
				+ " online player(s); each sees the red cue, then the animation, then receives the book.");
	}

	private int rerollTask(CommandSourceStack source, String target) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		UUID duoId = resolveDuo(runtime, target);
		if (duoId == null) return failure(source, "Target must be a duo UUID or an online member name");
		TaskAssignment current = runtime.gameService().state().taskAssignmentsByDuo().get(duoId);
		if (current == null) return failure(source, "Duo has no task assignment");
		GameService.ActionResult result = runtime.gameService().execute(new GameAction.RerollTask(duoId, current.id(), UUID.randomUUID()),
				new DecisionContext(runtime.configSnapshot().gameplay(), runtime.configSnapshot().taskCatalog()), actorId(source));
		return reportCommittedAction(source, result);
	}

	private int testTaskAnimation(CommandSourceStack source, ServerPlayer recipient) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		com.decalf.sessioncore.fabric.network.TaskPresentationSender.SendResult result = runtime.sendTestAnimation(recipient);
		if (result == com.decalf.sessioncore.fabric.network.TaskPresentationSender.SendResult.HANDED_OFF) {
			return success(source, "Sent a one-off task animation test to " + recipient.getGameProfile().name());
		}
		return failure(source, "Task animation test was not sent (" + result.name().toLowerCase(java.util.Locale.ROOT) + ")");
	}

	private int settleTask(CommandSourceStack source, String target, TaskOutcome outcome) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		UUID duoId = resolveDuo(runtime, target);
		if (duoId == null) return failure(source, "Target must be a duo UUID or an online member name");
		TaskAssignment current = runtime.gameService().state().taskAssignmentsByDuo().get(duoId);
		if (current == null) return failure(source, "Duo has no task assignment");
		GameService.ActionResult result = runtime.gameService().execute(new GameAction.SettleTask(duoId, current.id(), outcome),
				new DecisionContext(runtime.configSnapshot().gameplay()), actorId(source));
		return reportCommittedAction(source, result);
	}

	private static UUID resolveDuo(ServerRuntime runtime, String target) {
		GameState state = runtime.gameService().state();
		try {
			UUID id = UUID.fromString(target);
			if (id.toString().equalsIgnoreCase(target) && state.duos().containsKey(id)) return id;
		} catch (IllegalArgumentException ignored) { }
		ServerPlayer player = runtime.server().getPlayerList().getPlayerByName(target);
		if (player == null) return null;
		return state.duos().values().stream().filter(duo -> duo.playerA().equals(player.getUUID())
				|| duo.playerB().equals(player.getUUID())).map(Duo::id).findFirst().orElse(null);
	}

	private SuggestionProvider<CommandSourceStack> suggestDuos() {
		return new ServerOnlyCustomSuggestion() {
			@Override
			public java.util.concurrent.CompletableFuture<Suggestions> generate(MinecraftServer server,
					CommandContext<? extends SuggestionContext> context, SuggestionsBuilder builder) {
				ServerRuntime runtime = runtimeSupplier.get();
				if (runtime != null && runtime.isGameplayReady()) {
					runtime.gameService().state().duos().values().forEach(duo -> {
						builder.suggest(duo.id().toString());
						ServerPlayer a = server.getPlayerList().getPlayer(duo.playerA());
						ServerPlayer b = server.getPlayerList().getPlayer(duo.playerB());
						if (a != null) builder.suggest(a.getName().getString());
						if (b != null) builder.suggest(b.getName().getString());
					});
				}
				return builder.buildFuture();
			}
		}.toBrigadier();
	}

	private int action(CommandSourceStack source, GameAction action) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		if ((action instanceof GameAction.StartSession || action instanceof GameAction.ResumeSession)
				&& !runtime.ensureKeepInventoryForSession("before "
						+ (action instanceof GameAction.StartSession ? "session start" : "session resume"))) {
			return failure(source, "Session not started/resumed: " + runtime.keepInventoryDiagnostic());
		}
		DecisionContext decisionContext = action instanceof GameAction.StartSession
				? new DecisionContext(runtime.configSnapshot().gameplay(), runtime.configSnapshot().taskCatalog())
				: new DecisionContext(runtime.configSnapshot().gameplay());
		GameService.ActionResult result = runtime.gameService().execute(action, decisionContext, actorId(source));
		if (result.runtimeFaulted()) runtime.reconcileHud();
		if (!result.committed()) return failure(source, result.message());
		if (action instanceof GameAction.StartSession || action instanceof GameAction.ResumeSession) {
			runtime.reconcileLinkedHealth();
		} else if (action instanceof GameAction.PauseSession || action instanceof GameAction.EndSession) {
			runtime.resetLinkedVitalRuntimeState();
		} else if (action instanceof GameAction.ResetSessionCore) {
			runtime.resetLinkedVitalRuntimeState();
		}
		runtime.reconcileHud();
		int code = success(source, result.message() + " (revision " + result.state().revision() + ")");
		result.warning().ifPresent(warning -> source.sendFailure(Component.literal(warning)));
		return code;
	}

	private int pair(CommandSourceStack source, ServerPlayer playerA, ServerPlayer playerB, Long seconds) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		GameService service = runtime.gameService();
		SessionSettings settings = service.state().phase() == SessionPhase.IDLE || service.state().phase() == SessionPhase.ENDED
				? runtime.configSnapshot().gameplay() : service.state().settings();
		OptionalLong initialBalance = OptionalLong.empty();
		if (seconds != null) {
			try {
				if (seconds > settings.maximumBalanceTicks() / SessionSettings.TICKS_PER_SECOND) {
					return failure(source, "Initial seconds cannot exceed the configured maximum balance");
				}
				initialBalance = OptionalLong.of(SessionSettings.secondsToTicks(seconds));
			} catch (IllegalArgumentException | ArithmeticException invalid) {
				return failure(source, "Invalid initial seconds: " + seconds);
			}
		}
		GameAction.PairPlayers action = new GameAction.PairPlayers(UUID.randomUUID(), playerA.getUUID(),
				playerB.getUUID(), initialBalance);
		GameService.ActionResult result = service.execute(action, new DecisionContext(runtime.configSnapshot().gameplay()), actorId(source));
		if (result.runtimeFaulted()) runtime.reconcileHud();
		if (!result.committed()) return failure(source, result.message());
		runtime.reconcileLinkedHealth();
		runtime.reconcileHud();
		int code = success(source, "Paired " + playerA.getName().getString() + " and " + playerB.getName().getString()
				+ " (revision " + result.state().revision() + ")");
		result.warning().ifPresent(warning -> source.sendFailure(Component.literal(warning)));
		return code;
	}

	private int adjustTime(CommandSourceStack source, String target, GameAction.TimeOperation operation, long seconds) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		UUID playerId = resolveKnownPlayer(runtime, target);
		if (playerId == null) return failure(source, "Target must be online or an existing roster UUID");
		GameService.ActionResult result = runtime.gameService().execute(
				new GameAction.AdjustTime(playerId, operation, seconds),
				new DecisionContext(runtime.configSnapshot().gameplay()), actorId(source));
		return reportCommittedAction(source, result);
	}

	private int unpair(CommandSourceStack source, String target) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		UUID playerId = resolveKnownPlayer(runtime, target);
		if (playerId == null) return failure(source, "Target must be online or an existing roster UUID");
		GameService.ActionResult result = runtime.gameService().execute(
				new GameAction.UnpairPlayer(playerId),
				new DecisionContext(runtime.configSnapshot().gameplay()), actorId(source));
		if (result.committed()) runtime.reconcileLinkedHealth();
		return reportCommittedAction(source, result);
	}

	private static UUID resolveKnownPlayer(ServerRuntime runtime, String target) {
		ServerPlayer onlinePlayer = runtime.server().getPlayerList().getPlayerByName(target);
		if (onlinePlayer != null) return onlinePlayer.getUUID();
		try {
			UUID parsed = UUID.fromString(target);
			if (parsed.toString().equalsIgnoreCase(target) && runtime.gameService().state().duos().values().stream()
					.anyMatch(duo -> duo.playerA().equals(parsed) || duo.playerB().equals(parsed))) return parsed;
		} catch (IllegalArgumentException ignored) {
			// Names not online and UUIDs not in the roster are not resolved or materialized.
		}
		for (int index = 5; index <= 9; index++) {
			String testName = testPlayerName(index);
			if (testName.equalsIgnoreCase(target)) {
				UUID testId = testPlayerId(testName);
				if (runtime.gameService().state().duos().values().stream()
						.anyMatch(duo -> duo.playerA().equals(testId) || duo.playerB().equals(testId))) return testId;
			}
		}
		return null;
	}

	private static UUID testPlayerId(String name) {
		return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(java.nio.charset.StandardCharsets.UTF_8));
	}

	private static String testPlayerName(int index) {
		return "Test" + String.format(java.util.Locale.ROOT, "%02d", index);
	}

	private static String displayPlayer(UUID id) {
		if (id == null) return "none";
		for (int index = 5; index <= 9; index++) {
			String name = testPlayerName(index);
			if (testPlayerId(name).equals(id)) return name;
		}
		return id.toString();
	}

	private int reportCommittedAction(CommandSourceStack source, GameService.ActionResult result) {
		ServerRuntime runtime = runtimeSupplier.get();
		if (runtime != null && (result.committed() || result.runtimeFaulted())) runtime.reconcileHud();
		if (!result.committed()) return failure(source, result.message());
		int code = success(source, result.message() + " (revision " + result.state().revision() + ")");
		result.warning().ifPresent(warning -> source.sendFailure(Component.literal(warning)));
		return code;
	}

	private int retry(CommandSourceStack source) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		GameService.RetryResult result = runtime.gameService().retrySave();
		if (result.status() == GameService.RetryStatus.CONFIRMED) runtime.reconcileAfterSaveRetry();
		return result.status() == GameService.RetryStatus.CONFIRMED
				? success(source, result.message()) : failure(source, result.message());
	}

	private ServerRuntime readyRuntime(CommandSourceStack source) {
		ServerRuntime runtime = runtimeSupplier.get();
		if (runtime == null) {
			failure(source, "SessionCore runtime is not ready");
			return null;
		}
		if (!runtime.isGameplayReady()) {
			failure(source, "SessionCore gameplay is blocked: " + runtime.startupDiagnostic());
			return null;
		}
		return runtime;
	}

	private static UUID actorId(CommandSourceStack source) {
		return source.getEntity() instanceof ServerPlayer player ? player.getUUID() : null;
	}

	private static void appendDuo(StringBuilder message, Duo duo, SessionSettings settings) {
		message.append("\n").append(duo.id()).append(": ").append(displayPlayer(duo.playerA())).append(" + ")
				.append(displayPlayer(duo.playerB())).append(" | ").append(duo.remainingTicks() / SessionSettings.TICKS_PER_SECOND).append("s")
				.append(" | ").append(com.decalf.sessioncore.domain.LifeTierRules.derive(duo.remainingTicks(), settings));
	}

	private static int success(CommandSourceStack source, String message) {
		source.sendSuccess(() -> Component.literal(message), false);
		return 1;
	}

	private static int failure(CommandSourceStack source, String message) {
		source.sendFailure(Component.literal(message));
		return 0;
	}
}
