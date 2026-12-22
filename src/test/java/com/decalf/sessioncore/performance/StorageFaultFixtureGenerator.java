package com.decalf.sessioncore.performance;

import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.SessionSettings;
import com.decalf.sessioncore.persistence.StateCodec;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/** Creates startup fault inputs only beneath the dedicated M8 test run directory. */
public final class StorageFaultFixtureGenerator {
	private StorageFaultFixtureGenerator() { }

	public static void main(String[] args) throws Exception {
		if (args.length != 2) throw new IllegalArgumentException("Expected scenario and isolated M8 run directory");
		String scenario = args[0];
		Path runRoot = Path.of(args[1]).toAbsolutePath().normalize();
		Path serverRoot = runRoot.resolve("server");
		Path worldRoot = serverRoot.resolve("world");
		Path stateDirectory = worldRoot.resolve("sessioncore");
		Path configDirectory = serverRoot.resolve("config/sessioncore");
		if (!runRoot.startsWith(Path.of("run").toAbsolutePath().normalize())) {
			throw new IllegalArgumentException("M8 fixture directory must be under this project's run/ directory");
		}
		Files.createDirectories(runRoot);
		try (var existing = Files.list(runRoot)) {
			if (existing.findAny().isPresent()) {
				throw new IllegalArgumentException("M8 fixture directory is not empty; use a new disposable run directory");
			}
		}
		Files.createDirectories(stateDirectory);
		Files.createDirectories(serverRoot);
		Files.writeString(serverRoot.resolve("eula.txt"), "eula=true\n");
		Files.writeString(serverRoot.resolve("server.properties"), "server-ip=127.0.0.1\nserver-port=25566\n"
				+ "online-mode=false\nwhite-list=false\ndifficulty=normal\n");
		SessionSettings settings = SessionSettings.defaults();
		UUID first = UUID.nameUUIDFromBytes("OfflinePlayer:Alice".getBytes(java.nio.charset.StandardCharsets.UTF_8));
		UUID second = UUID.nameUUIDFromBytes("OfflinePlayer:Bob".getBytes(java.nio.charset.StandardCharsets.UTF_8));
		UUID duoId = UUID.nameUUIDFromBytes("m8-fixture-duo".getBytes(java.nio.charset.StandardCharsets.UTF_8));
		Duo duo = new Duo(duoId, first, second, settings.initialBalanceTicks());
		String activeState = new StateCodec().encode(GameState.create(1, SessionPhase.ACTIVE,
				1, settings, List.of(duo)));
		String idleState = new StateCodec().encode(GameState.empty(settings));
		switch (scenario) {
			case "clean" -> { }
			case "active-state" -> Files.writeString(stateDirectory.resolve("state.json"), activeState);
			case "corrupt-state" -> Files.writeString(stateDirectory.resolve("state.json"), "not valid JSON");
			case "unsupported-schema" -> Files.writeString(stateDirectory.resolve("state.json"), "{\"schemaVersion\":999}");
			case "missing-state-with-backup" -> Files.writeString(stateDirectory.resolve("state.json.bak"), activeState);
			case "corrupt-state-with-backup" -> {
				Files.writeString(stateDirectory.resolve("state.json"), "not valid JSON");
				Files.writeString(stateDirectory.resolve("state.json.bak"), activeState);
			}
			case "orphan-temp" -> {
				Files.writeString(stateDirectory.resolve("state.json"), idleState);
				Files.writeString(stateDirectory.resolve("state.json.tmp"), "uncommitted orphan fixture");
			}
			case "invalid-config" -> {
				Files.createDirectories(configDirectory);
				Files.writeString(configDirectory.resolve("config.json"), "{\"schemaVersion\":1,\"gameplay\":{}}");
			}
			default -> throw new IllegalArgumentException("Unknown M8 scenario: " + scenario);
		}
		System.out.println("Prepared M8 scenario '" + scenario + "' under " + runRoot);
	}
}
