package com.decalf.sessioncore.configuration;

import com.decalf.sessioncore.domain.EliminationPolicy;
import com.decalf.sessioncore.domain.RoleKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigLoaderTest {
	private static final String VALID_CONFIG = """
			{
			  "schemaVersion": 1,
			  "gameplay": {
			    "initialSeconds": 86400,
			    "maxSeconds": 604800,
			    "greenAboveSeconds": 57600,
			    "yellowAboveSeconds": 28800,
			    "deathPenaltySeconds": 3600,
			    "tickOfflineDuos": false,
			    "eliminationPolicy": "STATUS_ONLY",
			    "roleKind": "BOOGEYMAN"
			  },
			  "presentation": {
			    "hud": "ACTION_BAR",
			    "useScoreboardTeams": true
			  },
			  "storage": {
			    "checkpointSeconds": 60
			  }
			}
			""";

	@TempDir
	Path tempDirectory;
	private Path configDirectory;

	@BeforeEach
	void setUp() {
		configDirectory = tempDirectory.resolve("server").resolve("config");
	}

	@Test
	void createsAndLoadsBundledDefaultsOnFirstRun() {
		ConfigLoader loader = new ConfigLoader(configDirectory);

		ConfigSnapshot snapshot = loader.load();

		assertTrue(Files.isRegularFile(loader.configFile()));
		assertEquals(1_728_000, snapshot.gameplay().initialBalanceTicks());
		assertEquals(12_096_000, snapshot.gameplay().maximumBalanceTicks());
		assertEquals(72_000, snapshot.gameplay().deathPenaltyTicks());
		assertEquals(EliminationPolicy.STATUS_ONLY, snapshot.gameplay().eliminationPolicy());
		assertEquals(RoleKind.BOOGEYMAN, snapshot.gameplay().roleKind());
		assertEquals(HudMode.ACTION_BAR, snapshot.presentation().hud());
		assertEquals(60, snapshot.storage().checkpointSeconds());
		assertEquals(3, snapshot.taskCatalog().definitions().size());
	}

	@Test
	void parsesValidCustomizedSettings() throws IOException {
		writeConfig(VALID_CONFIG.replace("86400", "43200").replace("false", "true"));

		ConfigSnapshot snapshot = new ConfigLoader(configDirectory).load();

		assertEquals(864_000, snapshot.gameplay().initialBalanceTicks());
		assertTrue(snapshot.gameplay().tickOfflineDuos());
	}

	@Test
	void invalidTaskCatalogRejectsTheCombinedReloadCandidateWithoutChangingEitherFile() throws IOException {
		ConfigLoader loader = new ConfigLoader(configDirectory);
		ConfigSnapshot active = loader.load();
		Files.writeString(loader.configFile(), VALID_CONFIG.replace("86400", "43200"));
		Path tasksFile = configDirectory.resolve("tasks.json");
		String invalidTasks = "{\"schemaVersion\":2}";
		Files.writeString(tasksFile, invalidTasks);

		assertThrows(ConfigLoadException.class, loader::load);
		assertEquals(1_728_000, active.gameplay().initialBalanceTicks());
		assertEquals(VALID_CONFIG.replace("86400", "43200"), Files.readString(loader.configFile()));
		assertEquals(invalidTasks, Files.readString(tasksFile));
	}

	@Test
	void reloadCandidateReadsEditedTasksFileAndLeavesPreviouslyPublishedSnapshotFrozen() throws IOException {
		ConfigLoader loader = new ConfigLoader(configDirectory);
		ConfigSnapshot active = loader.load();
		Path tasksFile = configDirectory.resolve("tasks.json");
		String editedJson = Files.readString(tasksFile).replace("Silent Sabotage", "Sabotage Reloaded");
		Files.writeString(tasksFile, editedJson);

		ConfigSnapshot candidate = loader.load();

		assertEquals("Silent Sabotage", active.taskCatalog().definitions().getFirst().title());
		assertEquals("Sabotage Reloaded", candidate.taskCatalog().definitions().getFirst().title());
		assertFalse(active.taskCatalog().equals(candidate.taskCatalog()));
	}

	@Test
	void rejectsUnknownRootFieldWithItsPath() throws IOException {
		writeConfig(VALID_CONFIG.replace("\"schemaVersion\": 1,", "\"schemaVersion\": 1,\n  \"typo\": true,"));

		ConfigLoadException failure = assertThrows(ConfigLoadException.class, () -> new ConfigLoader(configDirectory).load());

		assertEquals("typo", failure.field());
	}

	@Test
	void rejectsUnknownNestedFieldWithItsPath() throws IOException {
		writeConfig(VALID_CONFIG.replace(
				"\"tickOfflineDuos\": false,",
				"\"tickOfflineDuos\": false,\n    \"offlineTicks\": false,"
		));

		ConfigLoadException failure = assertThrows(ConfigLoadException.class, () -> new ConfigLoader(configDirectory).load());

		assertEquals("gameplay.offlineTicks", failure.field());
	}

	@Test
	void rejectsDuplicateField() throws IOException {
		writeConfig(VALID_CONFIG.replace("\"schemaVersion\": 1,", "\"schemaVersion\": 1,\n  \"schemaVersion\": 1,"));

		ConfigLoadException failure = assertThrows(ConfigLoadException.class, () -> new ConfigLoader(configDirectory).load());

		assertEquals("schemaVersion", failure.field());
	}

	@Test
	void rejectsMissingRequiredField() throws IOException {
		writeConfig(VALID_CONFIG.replaceAll(",\\s*\"useScoreboardTeams\": true", ""));

		ConfigLoadException failure = assertThrows(ConfigLoadException.class, () -> new ConfigLoader(configDirectory).load());

		assertEquals("presentation.useScoreboardTeams", failure.field());
	}

	@Test
	void rejectsMalformedJson() throws IOException {
		writeConfig("{\"schemaVersion\": 1");

		ConfigLoadException failure = assertThrows(ConfigLoadException.class, () -> new ConfigLoader(configDirectory).load());

		assertEquals("$", failure.field());
	}

	@Test
	void rejectsUnsupportedSchemaVersion() throws IOException {
		writeConfig(VALID_CONFIG.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2"));

		ConfigLoadException failure = assertThrows(ConfigLoadException.class, () -> new ConfigLoader(configDirectory).load());

		assertEquals("schemaVersion", failure.field());
	}

	@Test
	void rejectsInvalidThresholdOrder() throws IOException {
		writeConfig(VALID_CONFIG.replace("\"yellowAboveSeconds\": 28800", "\"yellowAboveSeconds\": 57600"));

		ConfigLoadException failure = assertThrows(ConfigLoadException.class, () -> new ConfigLoader(configDirectory).load());

		assertEquals("gameplay.yellowAboveSeconds", failure.field());
	}

	@Test
	void rejectsFractionalGameplaySeconds() throws IOException {
		writeConfig(VALID_CONFIG.replace("\"initialSeconds\": 86400", "\"initialSeconds\": 86400.0"));

		ConfigLoadException failure = assertThrows(ConfigLoadException.class, () -> new ConfigLoader(configDirectory).load());

		assertEquals("gameplay.initialSeconds", failure.field());
	}

	@Test
	void rejectsUnsupportedPoliciesAndHudModes() throws IOException {
		writeConfig(VALID_CONFIG.replace("\"eliminationPolicy\": \"STATUS_ONLY\"", "\"eliminationPolicy\": \"SPECTATOR\""));
		assertEquals(EliminationPolicy.SPECTATOR, new ConfigLoader(configDirectory).load().gameplay().eliminationPolicy());

		writeConfig(VALID_CONFIG.replace("\"eliminationPolicy\": \"STATUS_ONLY\"", "\"eliminationPolicy\": \"UNKNOWN\""));

		ConfigLoadException policyFailure = assertThrows(
				ConfigLoadException.class, () -> new ConfigLoader(configDirectory).load()
		);
		assertEquals("gameplay.eliminationPolicy", policyFailure.field());

		writeConfig(VALID_CONFIG.replace("\"hud\": \"ACTION_BAR\"", "\"hud\": \"PUBLIC_BOSS_BAR\""));
		ConfigLoadException hudFailure = assertThrows(
				ConfigLoadException.class, () -> new ConfigLoader(configDirectory).load()
		);
		assertEquals("presentation.hud", hudFailure.field());

		writeConfig(VALID_CONFIG.replace("\"roleKind\": \"BOOGEYMAN\"", "\"roleKind\": \"UNKNOWN\""));
		ConfigLoadException roleFailure = assertThrows(
				ConfigLoadException.class, () -> new ConfigLoader(configDirectory).load()
		);
		assertEquals("gameplay.roleKind", roleFailure.field());
	}

	@Test
	void rejectsCheckpointIntervalsOutsideBounds() throws IOException {
		writeConfig(VALID_CONFIG.replace("\"checkpointSeconds\": 60", "\"checkpointSeconds\": 0"));

		ConfigLoadException failure = assertThrows(ConfigLoadException.class, () -> new ConfigLoader(configDirectory).load());

		assertEquals("storage.checkpointSeconds", failure.field());
	}

	@Test
	void preservesInvalidExistingFile() throws IOException {
		String invalid = VALID_CONFIG.replace("\"maxSeconds\": 604800", "\"maxSeconds\": 10");
		writeConfig(invalid);

		assertThrows(ConfigLoadException.class, () -> new ConfigLoader(configDirectory).load());

		assertEquals(invalid, Files.readString(configDirectory.resolve("config.json")));
		assertFalse(Files.exists(configDirectory.resolve("config.json.tmp")));
	}

	private void writeConfig(String json) throws IOException {
		Files.createDirectories(configDirectory);
		Files.writeString(configDirectory.resolve("config.json"), json);
	}
}
