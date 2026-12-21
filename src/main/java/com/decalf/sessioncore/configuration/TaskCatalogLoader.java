package com.decalf.sessioncore.configuration;

import com.decalf.sessioncore.domain.task.TaskCatalog;
import com.decalf.sessioncore.domain.task.TaskDefinition;
import com.decalf.sessioncore.domain.task.TriggerSpec;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Strict JSON boundary for task content, including live biome-registry validation when keys are supplied. */
public final class TaskCatalogLoader {
	private static final int SUPPORTED_SCHEMA_VERSION = 1;
	private static final String DEFAULT_RESOURCE = "/defaults/tasks.json";
	private final Path file;
	private final Set<String> knownBiomeKeys;

	/** Use on the server with the keys from its loaded biome registry. */
	public TaskCatalogLoader(Path configDirectory, Set<String> knownBiomeKeys) {
		this.file = Objects.requireNonNull(configDirectory, "configDirectory").toAbsolutePath().normalize().resolve("tasks.json");
		this.knownBiomeKeys = Set.copyOf(Objects.requireNonNull(knownBiomeKeys, "knownBiomeKeys"));
	}

	/** Use for offline validation when registry data is not available; identifiers are still syntax-checked. */
	public TaskCatalogLoader(Path configDirectory) {
		this.file = Objects.requireNonNull(configDirectory, "configDirectory").toAbsolutePath().normalize().resolve("tasks.json");
		this.knownBiomeKeys = null;
	}

	public Path file() { return file; }

	public String encode(TaskCatalog catalog) {
		Objects.requireNonNull(catalog, "catalog");
		StringWriter output = new StringWriter();
		try (JsonWriter writer = new JsonWriter(output)) {
			writer.setIndent("  ");
			writer.beginObject();
			writer.name("schemaVersion").value(SUPPORTED_SCHEMA_VERSION);
			writer.name("tasks").beginArray();
			for (TaskDefinition definition : catalog.definitions()) {
				writer.beginObject();
				writer.name("id").value(definition.id());
				writer.name("title").value(definition.title());
				writer.name("description").value(definition.description());
				writeTrigger(writer, definition.trigger());
				writer.name("rewardSeconds").value(definition.rewardSeconds());
				writer.name("penaltySeconds").value(definition.penaltySeconds());
				writer.endObject();
			}
			writer.endArray();
			writer.endObject();
			writer.flush();
		} catch (IOException failure) {
			throw new IllegalStateException("Could not encode task catalog", failure);
		}
		return output.toString();
	}

	private static void writeTrigger(JsonWriter writer, TriggerSpec trigger) throws IOException {
		writer.name("trigger").beginObject();
		if (trigger instanceof TriggerSpec.Manual) {
			writer.name("type").value("MANUAL");
		} else if (trigger instanceof TriggerSpec.PvpKill pvpKill) {
			writer.name("type").value("PVP_KILL");
			writer.name("count").value(pvpKill.count());
		} else if (trigger instanceof TriggerSpec.VisitBiome visitBiome) {
			writer.name("type").value("VISIT_BIOME");
			writer.name("biomes").beginArray();
			for (String biomeKey : visitBiome.biomeKeys().stream().sorted().toList()) writer.value(biomeKey);
			writer.endArray();
		} else {
			throw new IllegalArgumentException("Unsupported trigger type " + trigger.getClass().getName());
		}
		writer.endObject();
	}

	public TaskCatalog load() {
		createDefaultIfMissing();
		String json;
		try {
			json = Files.readString(file, StandardCharsets.UTF_8);
		} catch (IOException failure) {
			throw error("$file", "could not read file", failure);
		}
		try (JsonReader reader = new JsonReader(new StringReader(json))) {
			reader.setStrictness(Strictness.STRICT);
			TaskCatalog catalog = readRoot(reader);
			if (reader.peek() != JsonToken.END_DOCUMENT) throw error("$", "unexpected content after the root object");
			return catalog;
		} catch (ConfigLoadException failure) {
			throw failure;
		} catch (IOException | IllegalStateException failure) {
			throw error("$", "malformed JSON: " + failure.getMessage(), failure);
		}
	}

	private void createDefaultIfMissing() {
		try {
			Files.createDirectories(file.getParent());
		} catch (IOException failure) {
			throw error("$file", "could not create config directory", failure);
		}
		if (Files.exists(file)) return;
		try (InputStream defaults = TaskCatalogLoader.class.getResourceAsStream(DEFAULT_RESOURCE)) {
			if (defaults == null) throw error("$file", "bundled task defaults are missing");
			Files.writeString(file, new String(defaults.readAllBytes(), StandardCharsets.UTF_8), StandardCharsets.UTF_8,
					StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
		} catch (FileAlreadyExistsException ignored) {
			// Another initializer created the file; validate that file below.
		} catch (IOException failure) {
			throw error("$file", "could not create default task catalog", failure);
		}
	}

	private TaskCatalog readRoot(JsonReader reader) throws IOException {
		requireToken(reader, JsonToken.BEGIN_OBJECT, "$", "expected an object");
		reader.beginObject();
		Set<String> fields = new HashSet<>();
		Long schemaVersion = null;
		List<TaskDefinition> definitions = null;
		while (reader.hasNext()) {
			String name = nextField(reader, fields, "$");
			switch (name) {
				case "schemaVersion" -> schemaVersion = readLong(reader, "schemaVersion");
				case "tasks" -> definitions = readTasks(reader);
				default -> throw error(name, "unknown field");
			}
		}
		reader.endObject();
		requireFields(fields, Set.of("schemaVersion", "tasks"), "$");
		if (schemaVersion != SUPPORTED_SCHEMA_VERSION) throw error("schemaVersion", "unsupported schema version " + schemaVersion);
		try {
			return new TaskCatalog(definitions);
		} catch (IllegalArgumentException | NullPointerException failure) {
			throw error("tasks", failure.getMessage(), failure);
		}
	}

	private List<TaskDefinition> readTasks(JsonReader reader) throws IOException {
		requireToken(reader, JsonToken.BEGIN_ARRAY, "tasks", "expected an array");
		reader.beginArray();
		List<TaskDefinition> definitions = new ArrayList<>();
		Set<String> ids = new HashSet<>();
		int index = 0;
		while (reader.hasNext()) {
			String path = "tasks[" + index++ + "]";
			TaskDefinition definition = readTask(reader, path);
			if (!ids.add(definition.id())) throw error(path + ".id", "duplicate task ID " + definition.id());
			definitions.add(definition);
			if (definitions.size() > TaskCatalog.MAX_DEFINITIONS) {
				throw error("tasks", "catalog exceeds " + TaskCatalog.MAX_DEFINITIONS + " definitions");
			}
		}
		reader.endArray();
		return List.copyOf(definitions);
	}

	private TaskDefinition readTask(JsonReader reader, String path) throws IOException {
		requireToken(reader, JsonToken.BEGIN_OBJECT, path, "expected an object");
		reader.beginObject();
		Set<String> fields = new HashSet<>();
		String id = null, title = null, description = null;
		TriggerSpec trigger = null;
		Long rewardSeconds = null, penaltySeconds = null;
		while (reader.hasNext()) {
			String name = nextField(reader, fields, path);
			switch (name) {
				case "id" -> id = readString(reader, path + ".id");
				case "title" -> title = readString(reader, path + ".title");
				case "description" -> description = readString(reader, path + ".description");
				case "trigger" -> trigger = readTrigger(reader, path + ".trigger");
				case "rewardSeconds" -> rewardSeconds = readLong(reader, path + ".rewardSeconds");
				case "penaltySeconds" -> penaltySeconds = readLong(reader, path + ".penaltySeconds");
				default -> throw error(path + "." + name, "unknown field");
			}
		}
		reader.endObject();
		requireFields(fields, Set.of("id", "title", "description", "trigger", "rewardSeconds", "penaltySeconds"), path);
		try {
			return new TaskDefinition(id, title, description, trigger, rewardSeconds, penaltySeconds);
		} catch (IllegalArgumentException | NullPointerException failure) {
			throw error(path, failure.getMessage(), failure);
		}
	}

	private TriggerSpec readTrigger(JsonReader reader, String path) throws IOException {
		requireToken(reader, JsonToken.BEGIN_OBJECT, path, "expected an object");
		reader.beginObject();
		Set<String> fields = new HashSet<>();
		String type = null;
		Integer count = null;
		List<String> biomeKeys = null;
		while (reader.hasNext()) {
			String name = nextField(reader, fields, path);
			switch (name) {
				case "type" -> type = readString(reader, path + ".type");
				case "count" -> count = readInt(reader, path + ".count");
				case "biomes" -> biomeKeys = readBiomeKeys(reader, path + ".biomes");
				default -> throw error(path + "." + name, "unknown field");
			}
		}
		reader.endObject();
		if (type == null) throw error(path + ".type", "missing required field");
		try {
			return switch (type) {
				case "MANUAL" -> {
				requireExactFields(fields, Set.of("type"), path);
				yield new TriggerSpec.Manual();
			}
				case "PVP_KILL" -> {
				requireExactFields(fields, Set.of("type", "count"), path);
				if (count == null) throw error(path + ".count", "missing required field");
				yield new TriggerSpec.PvpKill(count);
			}
				case "VISIT_BIOME" -> {
				requireExactFields(fields, Set.of("type", "biomes"), path);
				if (biomeKeys == null) throw error(path + ".biomes", "missing required field");
				for (int index = 0; index < biomeKeys.size(); index++) {
					String key = biomeKeys.get(index);
					if (knownBiomeKeys != null && !knownBiomeKeys.contains(key)) {
						throw error(path + ".biomes[" + index + "]", "unknown biome registry key " + key);
					}
				}
				yield new TriggerSpec.VisitBiome(Set.copyOf(biomeKeys));
				}
				default -> throw error(path + ".type", "unsupported trigger type " + type);
			};
		} catch (IllegalArgumentException | NullPointerException failure) {
			throw error(path, failure.getMessage(), failure);
		}
	}

	private List<String> readBiomeKeys(JsonReader reader, String path) throws IOException {
		requireToken(reader, JsonToken.BEGIN_ARRAY, path, "expected an array");
		reader.beginArray();
		List<String> keys = new ArrayList<>();
		Set<String> unique = new HashSet<>();
		while (reader.hasNext()) {
			String key = readString(reader, path + "[" + keys.size() + "]");
			if (!unique.add(key)) throw error(path + "[" + keys.size() + "]", "duplicate biome key " + key);
			keys.add(key);
			if (keys.size() > TriggerSpec.VisitBiome.MAX_BIOMES) throw error(path, "too many biome keys");
		}
		reader.endArray();
		if (keys.isEmpty()) throw error(path, "must contain at least one biome key");
		return List.copyOf(keys);
	}

	private String readString(JsonReader reader, String path) throws IOException {
		requireToken(reader, JsonToken.STRING, path, "expected a string");
		return reader.nextString();
	}

	private int readInt(JsonReader reader, String path) throws IOException {
		long value = readLong(reader, path);
		if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) throw error(path, "integer is out of range");
		return (int) value;
	}

	private long readLong(JsonReader reader, String path) throws IOException {
		requireToken(reader, JsonToken.NUMBER, path, "expected an integer number");
		try {
			return Long.parseLong(reader.nextString());
		} catch (NumberFormatException failure) {
			throw error(path, "expected an integer in the supported range", failure);
		}
	}

	private String nextField(JsonReader reader, Set<String> fields, String parentPath) throws IOException {
		String name = reader.nextName();
		if (!fields.add(name)) throw error(parentPath.equals("$") ? name : parentPath + "." + name, "duplicate field");
		return name;
	}

	private void requireFields(Set<String> actual, Set<String> required, String path) {
		for (String field : required) {
			if (!actual.contains(field)) throw error(path.equals("$") ? field : path + "." + field, "missing required field");
		}
	}

	private void requireExactFields(Set<String> actual, Set<String> expected, String path) {
		requireFields(actual, expected, path);
		for (String field : actual) if (!expected.contains(field)) throw error(path + "." + field, "unknown field for trigger type");
	}

	private void requireToken(JsonReader reader, JsonToken expected, String path, String message) throws IOException {
		if (reader.peek() != expected) throw error(path, message);
	}

	private ConfigLoadException error(String path, String reason) { return new ConfigLoadException(file, path, reason); }
	private ConfigLoadException error(String path, String reason, Throwable cause) { return new ConfigLoadException(file, path, reason, cause); }
}
