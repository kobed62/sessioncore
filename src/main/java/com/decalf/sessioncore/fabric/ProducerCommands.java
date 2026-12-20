package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.application.GameService;
import com.decalf.sessioncore.domain.DecisionContext;
import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.GameAction;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.SessionSettings;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.permissions.PermissionCheck;

import java.util.Objects;
import java.util.UUID;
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
				.then(Commands.literal("retry-save").executes(context -> retry(context.getSource()))));

		dispatcher.register(Commands.literal("duo")
				.requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
				.then(Commands.literal("pair")
						.then(Commands.argument("playerA", EntityArgument.player())
								.then(Commands.argument("playerB", EntityArgument.player())
										.executes(context -> pair(context.getSource(),
												EntityArgument.getPlayer(context, "playerA"),
												EntityArgument.getPlayer(context, "playerB"), null))
										.then(Commands.argument("seconds", IntegerArgument.integer(1))
											.executes(context -> pair(context.getSource(),
													EntityArgument.getPlayer(context, "playerA"),
													EntityArgument.getPlayer(context, "playerB"),
													(long) IntegerArgument.getInteger(context, "seconds"))))))));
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
		message.append("\nDuos: ");
		if (state.duos().isEmpty()) message.append("none");
		else state.duos().values().stream().sorted((left, right) -> left.id().compareTo(right.id()))
				.forEach(duo -> appendDuo(message, duo));
		message.append("\nClock progression, tasks, and roles are not implemented yet.");
		return success(source, message.toString());
	}

	private int action(CommandSourceStack source, GameAction action) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		GameService.ActionResult result = runtime.gameService().execute(action,
				new DecisionContext(runtime.configSnapshot().gameplay()), actorId(source));
		if (!result.committed()) return failure(source, result.message());
		int code = success(source, result.message() + " (revision " + result.state().revision() + ")");
		result.warning().ifPresent(warning -> source.sendFailure(Component.literal(warning)));
		return code;
	}

	private int pair(CommandSourceStack source, ServerPlayer playerA, ServerPlayer playerB, Long seconds) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		SessionSettings settings = runtime.configSnapshot().gameplay();
		if (seconds != null) {
			try {
				if (seconds > settings.maximumBalanceTicks() / SessionSettings.TICKS_PER_SECOND) {
					return failure(source, "Initial seconds cannot exceed the configured maximum balance");
				}
				settings = new SessionSettings(SessionSettings.secondsToTicks(seconds), settings.maximumBalanceTicks(),
						settings.greenThresholdTicks(), settings.yellowThresholdTicks(), settings.deathPenaltyTicks(),
						settings.tickOfflineDuos(), settings.eliminationPolicy(), settings.roleKind());
			} catch (IllegalArgumentException | ArithmeticException invalid) {
				return failure(source, "Invalid initial seconds: " + seconds);
			}
		}
		GameAction.PairPlayers action = new GameAction.PairPlayers(UUID.randomUUID(), playerA.getUUID(), playerB.getUUID());
		GameService.ActionResult result = runtime.gameService().execute(action, new DecisionContext(settings), actorId(source));
		if (!result.committed()) return failure(source, result.message());
		int code = success(source, "Paired " + playerA.getName().getString() + " and " + playerB.getName().getString()
				+ " (revision " + result.state().revision() + ")");
		result.warning().ifPresent(warning -> source.sendFailure(Component.literal(warning)));
		return code;
	}

	private int retry(CommandSourceStack source) {
		ServerRuntime runtime = readyRuntime(source);
		if (runtime == null) return 0;
		GameService.RetryResult result = runtime.gameService().retrySave();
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

	private static void appendDuo(StringBuilder message, Duo duo) {
		message.append("\n").append(duo.id()).append(": ").append(duo.playerA()).append(" + ")
				.append(duo.playerB()).append(" | ").append(duo.remainingTicks() / SessionSettings.TICKS_PER_SECOND).append("s");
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
