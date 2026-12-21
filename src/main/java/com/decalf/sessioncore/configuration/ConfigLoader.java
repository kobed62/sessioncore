package com.decalf.sessioncore.configuration;

import com.decalf.sessioncore.domain.task.TaskCatalog;
import com.decalf.sessioncore.domain.EliminationPolicy;
import com.decalf.sessioncore.domain.RoleKind;
import com.decalf.sessioncore.domain.SessionSettings;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Set;

public final class ConfigLoader {
	private static final int SUPPORTED_SCHEMA_VERSION = 1;
	private static final String DEFAULT_RESOURCE = "/defaults/config.json";

	private final Path configFile;
	private final Path configDirectory;
	private final Set<String> knownBiomeKeys;

	public ConfigLoader(Path configDirectory) {
		this(configDirectory, null);
	}

	/** Pass the live server registry keys to validate biome triggers against the actual loaded world. */
	public ConfigLoader(Path configDirectory, Set<String> knownBiomeKeys) {
		this.configDirectory = configDirectory.toAbsolutePath().normalize();
		this.configFile = this.configDirectory.resolve("config.json");
		this.knownBiomeKeys = knownBiomeKeys == null ? null : Set.copyOf(knownBiomeKeys);
	}

	public ConfigSnapshot load() {
		createDefaultIfMissing();
		String json;
		try {
			json = Files.readString(configFile, StandardCharsets.UTF_8);
		} catch (IOException failure) {
			throw error("$file", "could not read file", failure);
		}

		try (JsonReader reader = new JsonReader(new StringReader(json))) {
			reader.setStrictness(Strictness.STRICT);
			ConfigSnapshot snapshot = readRoot(reader);
			if (reader.peek() != JsonToken.END_DOCUMENT) {
				throw error("$", "unexpected content after the root object");
			}
			return snapshot;
		} catch (ConfigLoadException failure) {
			throw failure;
		} catch (IOException | IllegalStateException failure) {
			throw error("$", "malformed JSON: " + failure.getMessage(), failure);
		}
	}

	public Path configFile() {
		return configFile;
	}

	private void createDefaultIfMissing() {
		try {
			Path parent = configFile.getParent();
			if (parent != null) {
				Files.createDirectories(parent);
			}
		} catch (IOException failure) {
			throw error("$file", "could not create config directory", failure);
		}
		if (Files.exists(configFile)) {
			return;
		}

		try (InputStream defaults = ConfigLoader.class.getResourceAsStream(DEFAULT_RESOURCE)) {
			if (defaults == null) {
				throw error("$file", "bundled defaults are missing");
			}
			String json = new String(defaults.readAllBytes(), StandardCharsets.UTF_8);
			Files.writeString(
					configFile,
					json,
					StandardCharsets.UTF_8,
					StandardOpenOption.CREATE_NEW,
					StandardOpenOption.WRITE
			);
		} catch (FileAlreadyExistsException ignored) {
			// Another initializer created the file; validate that file below.
		} catch (IOException failure) {
			throw error("$file", "could not create default config", failure);
		}
	}

	private ConfigSnapshot readRoot(JsonReader reader) throws IOException {
		requireToken(reader, JsonToken.BEGIN_OBJECT, "$", "expected an object");
		reader.beginObject();
		Set<String> fields = new HashSet<>();
		Long schemaVersion = null;
		SessionSettings gameplay = null;
		PresentationSettings presentation = null;
		StorageSettings storage = null;
		while (reader.hasNext()) {
			String name = nextField(reader, fields, "$");
			switch (name) {
				case "schemaVersion" -> schemaVersion = readLong(reader, "schemaVersion");
				case "gameplay" -> gameplay = readGameplay(reader);
				case "presentation" -> presentation = readPresentation(reader);
				case "storage" -> storage = readStorage(reader);
				default -> throw error(name, "unknown field");
			}
		}
		reader.endObject();
		requireFields(fields, Set.of("schemaVersion", "gameplay", "presentation", "storage"), "$");
		if (schemaVersion != SUPPORTED_SCHEMA_VERSION) {
			throw error("schemaVersion", "unsupported schema version " + schemaVersion);
		}
		TaskCatalog taskCatalog = knownBiomeKeys == null
				? new TaskCatalogLoader(configDirectory).load()
				: new TaskCatalogLoader(configDirectory, knownBiomeKeys).load();
		return new ConfigSnapshot(gameplay, presentation, storage, taskCatalog);
	}

	private SessionSettings readGameplay(JsonReader reader) throws IOException {
		String path = "gameplay";
		requireToken(reader, JsonToken.BEGIN_OBJECT, path, "expected an object");
		reader.beginObject();
		Set<String> fields = new HashSet<>();
		Long initialSeconds = null;
		Long maximumSeconds = null;
		Long greenSeconds = null;
		Long yellowSeconds = null;
		Long deathPenaltySeconds = null;
		Boolean tickOfflineDuos = null;
		EliminationPolicy eliminationPolicy = null;
		RoleKind roleKind = null;
		while (reader.hasNext()) {
			String name = nextField(reader, fields, path);
			switch (name) {
				case "initialSeconds" -> initialSeconds = readLong(reader, path + ".initialSeconds");
				case "maxSeconds" -> maximumSeconds = readLong(reader, path + ".maxSeconds");
				case "greenAboveSeconds" -> greenSeconds = readLong(reader, path + ".greenAboveSeconds");
				case "yellowAboveSeconds" -> yellowSeconds = readLong(reader, path + ".yellowAboveSeconds");
				case "deathPenaltySeconds" -> deathPenaltySeconds = readLong(reader, path + ".deathPenaltySeconds");
				case "tickOfflineDuos" -> tickOfflineDuos = readBoolean(reader, path + ".tickOfflineDuos");
				case "eliminationPolicy" -> eliminationPolicy = readEnum(reader, path + ".eliminationPolicy", EliminationPolicy.class);
				case "roleKind" -> roleKind = readEnum(reader, path + ".roleKind", RoleKind.class);
				default -> throw error(path + "." + name, "unknown field");
			}
		}
		reader.endObject();
		requireFields(fields, Set.of(
				"initialSeconds", "maxSeconds", "greenAboveSeconds", "yellowAboveSeconds",
			"deathPenaltySeconds", "tickOfflineDuos", "eliminationPolicy"
		), path);

		return createGameplaySettings(
				initialSeconds,
				maximumSeconds,
				greenSeconds,
				yellowSeconds,
				deathPenaltySeconds,
				tickOfflineDuos,
				eliminationPolicy,
			roleKind == null ? RoleKind.BOOGEYMAN : roleKind
		);
	}

	private PresentationSettings readPresentation(JsonReader reader) throws IOException {
		String path = "presentation";
		requireToken(reader, JsonToken.BEGIN_OBJECT, path, "expected an object");
		reader.beginObject();
		Set<String> fields = new HashSet<>();
		HudMode hud = null;
		Boolean useScoreboardTeams = null;
		while (reader.hasNext()) {
			String name = nextField(reader, fields, path);
			switch (name) {
				case "hud" -> hud = readEnum(reader, path + ".hud", HudMode.class);
				case "useScoreboardTeams" -> useScoreboardTeams = readBoolean(reader, path + ".useScoreboardTeams");
				default -> throw error(path + "." + name, "unknown field");
			}
		}
		reader.endObject();
		requireFields(fields, Set.of("hud", "useScoreboardTeams"), path);
		return new PresentationSettings(hud, useScoreboardTeams);
	}

	private StorageSettings readStorage(JsonReader reader) throws IOException {
		String path = "storage";
		requireToken(reader, JsonToken.BEGIN_OBJECT, path, "expected an object");
		reader.beginObject();
		Set<String> fields = new HashSet<>();
		Long checkpointSeconds = null;
		while (reader.hasNext()) {
			String name = nextField(reader, fields, path);
			if (!name.equals("checkpointSeconds")) {
				throw error(path + "." + name, "unknown field");
			}
			checkpointSeconds = readLong(reader, path + ".checkpointSeconds");
		}
		reader.endObject();
		requireFields(fields, Set.of("checkpointSeconds"), path);
		if (checkpointSeconds < StorageSettings.MIN_CHECKPOINT_SECONDS
				|| checkpointSeconds > StorageSettings.MAX_CHECKPOINT_SECONDS) {
			throw error(path + ".checkpointSeconds", "must be between 1 and 3600 seconds");
		}
		return new StorageSettings(Math.toIntExact(checkpointSeconds));
	}

	private SessionSettings createGameplaySettings(
			long initial,
			long maximum,
			long green,
			long yellow,
			long deathPenalty,
			boolean tickOfflineDuos,
			EliminationPolicy eliminationPolicy,
			RoleKind roleKind
	) {
		if (initial <= 0) {
			throw error("gameplay.initialSeconds", "must be positive");
		}
		if (maximum < initial) {
			throw error("gameplay.maxSeconds", "must be at least initialSeconds");
		}
		if (yellow <= 0 || yellow >= green) {
			throw error("gameplay.yellowAboveSeconds", "must be positive and lower than greenAboveSeconds");
		}
		if (green > maximum) {
			throw error("gameplay.greenAboveSeconds", "cannot exceed maxSeconds");
		}
		if (deathPenalty <= 0 || deathPenalty > maximum) {
			throw error("gameplay.deathPenaltySeconds", "must be positive and no greater than maxSeconds");
		}
		return new SessionSettings(
				convertSeconds(initial, "gameplay.initialSeconds"),
				convertSeconds(maximum, "gameplay.maxSeconds"),
				convertSeconds(green, "gameplay.greenAboveSeconds"),
				convertSeconds(yellow, "gameplay.yellowAboveSeconds"),
				convertSeconds(deathPenalty, "gameplay.deathPenaltySeconds"),
				tickOfflineDuos,
				eliminationPolicy,
				roleKind
		);
	}

	private long convertSeconds(long seconds, String path) {
		try {
			return SessionSettings.secondsToTicks(seconds);
		} catch (RuntimeException failure) {
			throw error(path, "cannot be converted to ticks", failure);
		}
	}

	private long readLong(JsonReader reader, String path) throws IOException {
		requireToken(reader, JsonToken.NUMBER, path, "expected an integer number");
		String value = reader.nextString();
		try {
			return Long.parseLong(value);
		} catch (NumberFormatException failure) {
			throw error(path, "expected an integer in the supported range", failure);
		}
	}

	private boolean readBoolean(JsonReader reader, String path) throws IOException {
		requireToken(reader, JsonToken.BOOLEAN, path, "expected true or false");
		return reader.nextBoolean();
	}

	private <E extends Enum<E>> E readEnum(JsonReader reader, String path, Class<E> enumType) throws IOException {
		requireToken(reader, JsonToken.STRING, path, "expected a supported string value");
		String value = reader.nextString();
		try {
			return Enum.valueOf(enumType, value);
		} catch (IllegalArgumentException failure) {
			throw error(path, "unsupported value " + value, failure);
		}
	}

	private String nextField(JsonReader reader, Set<String> fields, String parentPath) throws IOException {
		String name = reader.nextName();
		if (!fields.add(name)) {
			throw error(parentPath.equals("$") ? name : parentPath + "." + name, "duplicate field");
		}
		return name;
	}

	private void requireFields(Set<String> actual, Set<String> required, String path) {
		for (String field : required) {
			if (!actual.contains(field)) {
				throw error(path.equals("$") ? field : path + "." + field, "missing required field");
			}
		}
	}

	private void requireToken(JsonReader reader, JsonToken expected, String path, String message) throws IOException {
		if (reader.peek() != expected) {
			throw error(path, message);
		}
	}

	private ConfigLoadException error(String field, String reason) {
		return new ConfigLoadException(configFile, field, reason);
	}

	private ConfigLoadException error(String field, String reason, Throwable cause) {
		return new ConfigLoadException(configFile, field, reason, cause);
	}
}
