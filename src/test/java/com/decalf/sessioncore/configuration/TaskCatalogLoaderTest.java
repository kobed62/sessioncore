package com.decalf.sessioncore.configuration;

import com.decalf.sessioncore.domain.task.TaskCatalog;
import com.decalf.sessioncore.domain.task.TaskDefinition;
import com.decalf.sessioncore.domain.task.TaskStatus;
import com.decalf.sessioncore.domain.task.TriggerSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TaskCatalogLoaderTest {
	@TempDir Path tempDirectory;

	@Test
	void createsDefaultCatalogWithAllSupportedTriggerShapes() {
		TaskCatalogLoader loader = loader(Set.of("minecraft:badlands"));
		TaskCatalog catalog = loader.load();

		assertTrue(Files.isRegularFile(loader.file()));
		assertEquals(3, catalog.definitions().size());
		assertInstanceOf(TriggerSpec.Manual.class, catalog.definitions().get(0).trigger());
		assertInstanceOf(TriggerSpec.PvpKill.class, catalog.definitions().get(1).trigger());
		assertEquals(Set.of("minecraft:badlands"),
				assertInstanceOf(TriggerSpec.VisitBiome.class, catalog.definitions().get(2).trigger()).biomeKeys());
		assertArrayEquals(new TaskStatus[] { TaskStatus.PENDING, TaskStatus.COMPLETE, TaskStatus.FAILED, TaskStatus.VOIDED },
				TaskStatus.values());
	}

	@Test
	void catalogDefinitionsRoundTripThroughTheStrictCodec() throws IOException {
		TaskCatalogLoader loader = loader(Set.of("minecraft:badlands"));
		TaskCatalog original = loader.load();
		Files.writeString(loader.file(), loader.encode(original));
		assertEquals(original, loader.load());
	}

	@Test
	void rejectsDuplicateIdsAndUnknownFields() throws IOException {
		TaskCatalogLoader loader = loader(Set.of("minecraft:badlands"));
		loader.load();
		String defaults = Files.readString(loader.file());
		write(defaults.replace("\"id\": \"duel\"", "\"id\": \"silent_sabotage\""));
		assertEquals("tasks[1].id", assertThrows(ConfigLoadException.class, loader::load).field());

		write(defaults.replace("\"title\"", "\"titel\""));
		assertEquals("tasks[0].titel", assertThrows(ConfigLoadException.class, loader::load).field());
	}

	@Test
	void rejectsUnknownTriggerUnknownBiomeAndMalformedParameters() throws IOException {
		TaskCatalogLoader loader = loader(Set.of("minecraft:badlands"));
		loader.load();
		String defaults = Files.readString(loader.file());
		write(defaults.replace("\"PVP_KILL\"", "\"NON_PVP_KILL\""));
		assertEquals("tasks[1].trigger.type", assertThrows(ConfigLoadException.class, loader::load).field());

		write(defaults.replace("minecraft:badlands", "minecraft:not_a_biome"));
		assertTrue(assertThrows(ConfigLoadException.class, loader::load).getMessage().contains("unknown biome registry key"));

		write(defaults.replace("\"count\": 1", "\"count\": 0"));
		assertTrue(assertThrows(ConfigLoadException.class, loader::load).getMessage().contains("out of range"));

		write(defaults.replace("\"penaltySeconds\": 1800", "\"penaltySeconds\": -1"));
		assertTrue(assertThrows(ConfigLoadException.class, loader::load).getMessage().contains("Penalty seconds"));

		write(defaults.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2"));
		assertEquals("schemaVersion", assertThrows(ConfigLoadException.class, loader::load).field());
	}

	@Test
	void invalidExistingCatalogIsPreservedInsteadOfReplacedByDefaults() throws IOException {
		TaskCatalogLoader loader = loader(Set.of("minecraft:badlands"));
		String invalid = "{\"schemaVersion\": 2}";
		Files.createDirectories(loader.file().getParent());
		Files.writeString(loader.file(), invalid);

		assertThrows(ConfigLoadException.class, loader::load);
		assertEquals(invalid, Files.readString(loader.file()));
	}

	@Test
	void validatesTextAndRewardBoundsInThePureDefinition() {
		assertThrows(IllegalArgumentException.class,
				() -> new TaskDefinition("UPPER", "Title", "Description", new TriggerSpec.Manual(), 0, 0));
		assertThrows(IllegalArgumentException.class,
				() -> new TaskDefinition("valid", "Title", "Description", new TriggerSpec.Manual(), -1, 0));
		assertThrows(IllegalArgumentException.class,
				() -> new TriggerSpec.VisitBiome(Set.of()));
		assertThrows(IllegalArgumentException.class,
				() -> new TriggerSpec.PvpKill(0));
	}

	private TaskCatalogLoader loader(Set<String> knownBiomeKeys) {
		return new TaskCatalogLoader(tempDirectory.resolve("config"), knownBiomeKeys);
	}

	private void write(String json) throws IOException {
		TaskCatalogLoader loader = loader(Set.of("minecraft:badlands"));
		Files.createDirectories(loader.file().getParent());
		Files.writeString(loader.file(), json);
	}
}
