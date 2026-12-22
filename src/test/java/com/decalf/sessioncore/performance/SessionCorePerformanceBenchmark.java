package com.decalf.sessioncore.performance;

import com.decalf.sessioncore.application.AuditSink;
import com.decalf.sessioncore.application.StateStore;
import com.decalf.sessioncore.audit.JsonlAuditSink;
import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.GameAction;
import com.decalf.sessioncore.domain.GameEngine;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.SessionSettings;
import com.decalf.sessioncore.persistence.JsonStateStore;
import com.decalf.sessioncore.persistence.StateCodec;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/** Host-local diagnostic. Results are not a supported-capacity or production-host guarantee. */
public final class SessionCorePerformanceBenchmark {
	private static final int WARMUP_SAMPLES = 500;
	private static final int MEASURED_SAMPLES = 2_000;
	private static volatile Object blackhole;

	private SessionCorePerformanceBenchmark() { }

	public static void main(String[] args) throws Exception {
		System.out.println("SessionCore performance diagnostic");
		System.out.println("java=" + System.getProperty("java.version"));
		System.out.println("os=" + System.getProperty("os.name") + " " + System.getProperty("os.version")
				+ " / " + System.getProperty("os.arch"));
		System.out.println("availableProcessors=" + Runtime.getRuntime().availableProcessors());
		System.out.println("workingDirectory=" + Path.of(".").toAbsolutePath().normalize());
		System.out.println("warmupSamples=" + WARMUP_SAMPLES + " measuredSamples=" + MEASURED_SAMPLES);
		System.out.println("| Stage | Duos | Samples | Unit | p50 | p95 | p99 | max |");
		System.out.println("|---|---:|---:|---|---:|---:|---:|---:|");
		for (int duoCount : List.of(10, 20)) {
			Fixture fixture = fixture(duoCount);
			GameEngine engine = new GameEngine();
			GameAction.AdvanceTick tick = new GameAction.AdvanceTick(fixture.onlinePlayers());
			measureAndPrint("GameEngine.apply", duoCount, "us", () -> blackhole = engine.apply(
					fixture.activeState(), tick, com.decalf.sessioncore.domain.DecisionContext.usingCurrentSettings(fixture.activeState())));
			measureAndPrint("GameState construction", duoCount, "us", () -> blackhole = copyWithRevision(fixture.activeState(), 1));
			StateCodec codec = new StateCodec();
			measureAndPrint("StateCodec.encode", duoCount, "us", () -> blackhole = codec.encode(fixture.activeState()));
			measureStore(duoCount, fixture.activeState());
			measureAudit(duoCount);
		}
		System.out.println("50 ms game tick budget = 50,000 us; only tick-path measurements are directly comparable to that budget.");
		System.out.println("Durable commit and audit rows include filesystem force/rename and depend on this host/storage configuration.");
		System.out.println("Client rendering, Minecraft callback overhead, network delivery, and production-host storage are not measured here.");
	}

	private static void measureAndPrint(String stage, int duoCount, String unit, Runnable operation) {
		long[] samples = measure(operation, MEASURED_SAMPLES);
		print(stage, duoCount, unit, samples);
	}

	private static long[] measure(Runnable operation, int sampleCount) {
		for (int index = 0; index < WARMUP_SAMPLES; index++) operation.run();
		long[] samples = new long[sampleCount];
		for (int index = 0; index < samples.length; index++) {
			long start = System.nanoTime();
			operation.run();
			samples[index] = System.nanoTime() - start;
		}
		return samples;
	}

	private static void measureStore(int duoCount, GameState initial) throws Exception {
		Path root = Files.createTempDirectory(Path.of(".").toAbsolutePath().normalize(), "sessioncore-perf-store-");
		try {
			JsonStateStore store = new JsonStateStore(root.resolve("world"));
			GameState baseline = copyWithRevision(initial, 0);
			if (!(store.commit(baseline) instanceof StateStore.Confirmed))
				throw new IllegalStateException("Could not create benchmark baseline state");
			long revision = 1;
			for (int index = 0; index < WARMUP_SAMPLES; index++) {
				GameState candidate = copyWithRevision(initial, revision++);
				if (!(store.commit(candidate) instanceof StateStore.Confirmed))
					throw new IllegalStateException("Benchmark warmup save failed");
			}
			long[] samples = new long[MEASURED_SAMPLES];
			for (int index = 0; index < samples.length; index++) {
				GameState candidate = copyWithRevision(initial, revision++);
				long start = System.nanoTime();
				StateStore.CommitResult result = store.commit(candidate);
				samples[index] = System.nanoTime() - start;
				if (!(result instanceof StateStore.Confirmed)) throw new IllegalStateException("Benchmark state save failed: " + result);
				blackhole = candidate;
			}
			print("JsonStateStore.commit", duoCount, "us", samples);
		} finally {
			deleteTree(root);
		}
	}

	private static void measureAudit(int duoCount) throws Exception {
		Path root = Files.createTempDirectory(Path.of(".").toAbsolutePath().normalize(), "sessioncore-perf-audit-");
		try {
			JsonlAuditSink sink = new JsonlAuditSink(root.resolve("world"));
			AtomicLong sequence = new AtomicLong();
			long[] samples = new long[MEASURED_SAMPLES];
			for (int index = 0; index < WARMUP_SAMPLES; index++) {
				sink.append(auditEntry(sequence.getAndIncrement()));
			}
			for (int index = 0; index < samples.length; index++) {
				AuditSink.AuditEntry entry = auditEntry(sequence.getAndIncrement());
				long start = System.nanoTime();
				sink.append(entry);
				samples[index] = System.nanoTime() - start;
			}
			print("JsonlAuditSink.append", duoCount, "us", samples);
		} finally {
			deleteTree(root);
		}
	}

	private static AuditSink.AuditEntry auditEntry(long sequence) {
		return new AuditSink.AuditEntry(Instant.now(), new UUID(0, sequence + 1), "DUO_TIME_CHANGED", null,
				sequence + 1, "COMMITTED", Map.of("previousTicks", 100L, "newTicks", 80L, "deltaTicks", -20L));
	}

	private static void print(String stage, int duoCount, String unit, long[] samples) {
		long[] sorted = samples.clone();
		Arrays.sort(sorted);
		System.out.printf(java.util.Locale.ROOT, "| %s | %d | %d | %s | %.3f | %.3f | %.3f | %.3f |%n",
				stage, duoCount, samples.length, unit, percentile(sorted, .50) / divisor(unit),
				percentile(sorted, .95) / divisor(unit), percentile(sorted, .99) / divisor(unit),
				sorted[sorted.length - 1] / divisor(unit));
	}

	private static long percentile(long[] sorted, double quantile) {
		return sorted[Math.min(sorted.length - 1, (int) Math.ceil(quantile * sorted.length) - 1)];
	}

	private static double divisor(String unit) { return unit.equals("ms") ? 1_000_000.0 : 1_000.0; }

	private static GameState copyWithRevision(GameState state, long revision) {
		return new GameState(revision, state.phase(), state.sessionNumber(), state.settings(), state.duos(),
				state.taskAssignmentsByDuo(), state.noticesByPlayer(), state.pendingPartnerDeaths(), state.roleAssignment());
	}

	private static Fixture fixture(int duoCount) {
		SessionSettings defaults = SessionSettings.defaults();
		Map<UUID, Duo> duos = new HashMap<>();
		Set<UUID> online = new HashSet<>();
		for (int index = 0; index < duoCount; index++) {
			UUID duoId = id("duo-" + index);
			UUID first = id("player-a-" + index);
			UUID second = id("player-b-" + index);
			duos.put(duoId, new Duo(duoId, first, second, defaults.initialBalanceTicks()));
			online.add(first);
			online.add(second);
		}
		return new Fixture(new GameState(0, SessionPhase.ACTIVE, 1, defaults, duos), Set.copyOf(online));
	}

	private static UUID id(String name) {
		return UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
	}

	private static void deleteTree(Path root) throws Exception {
		try (var paths = Files.walk(root)) {
			for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
		}
	}

	private record Fixture(GameState activeState, Set<UUID> onlinePlayers) { }
}
