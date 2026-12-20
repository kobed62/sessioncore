package com.decalf.sessioncore.persistence;

import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.EliminationPolicy;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.RoleKind;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.SessionSettings;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class StateCodec {
	public static final int SCHEMA_VERSION = 1;

	public String encode(GameState state) {
		if (state == null) {
			throw new NullPointerException("state");
		}
		StringWriter output = new StringWriter();
		try (JsonWriter writer = new JsonWriter(output)) {
			writer.setIndent("  ");
			writer.beginObject();
			writer.name("schemaVersion").value(SCHEMA_VERSION);
			writer.name("revision").value(state.revision());
			writer.name("phase").value(state.phase().name());
			writer.name("sessionNumber").value(state.sessionNumber());
			writeSettings(writer, state.settings());
			writer.name("duos").beginArray();
			state.duos().values().stream()
					.sorted(Comparator.comparing(duo -> duo.id().toString()))
					.forEach(duo -> writeDuo(writer, duo));
			writer.endArray();
			writer.endObject();
			writer.flush();
		} catch (IOException failure) {
			throw new IllegalStateException("Could not encode game state", failure);
		}
		return output.toString();
	}

	public GameState decode(String json) {
		if (json == null) {
			throw new NullPointerException("json");
		}
		try (JsonReader reader = new JsonReader(new StringReader(json))) {
			reader.setStrictness(Strictness.STRICT);
			GameState state = readRoot(reader);
			if (reader.peek() != JsonToken.END_DOCUMENT) {
				throw malformed("$", "unexpected content after the root object");
			}
			return state;
		} catch (StateCodecException failure) {
			throw failure;
		} catch (IOException | IllegalStateException failure) {
			throw new StateCodecException(
					StateCodecException.Kind.MALFORMED,
					"$",
					"Malformed state JSON: " + failure.getMessage(),
					failure
			);
		}
	}

	private void writeSettings(JsonWriter writer, SessionSettings settings) throws IOException {
		writer.name("roundSettings").beginObject();
		writer.name("initialSeconds").value(toSeconds(settings.initialBalanceTicks(), "roundSettings.initialSeconds"));
		writer.name("maxSeconds").value(toSeconds(settings.maximumBalanceTicks(), "roundSettings.maxSeconds"));
		writer.name("greenAboveSeconds").value(toSeconds(settings.greenThresholdTicks(), "roundSettings.greenAboveSeconds"));
		writer.name("yellowAboveSeconds").value(toSeconds(settings.yellowThresholdTicks(), "roundSettings.yellowAboveSeconds"));
		writer.name("deathPenaltySeconds").value(toSeconds(settings.deathPenaltyTicks(), "roundSettings.deathPenaltySeconds"));
		writer.name("tickOfflineDuos").value(settings.tickOfflineDuos());
		writer.name("eliminationPolicy").value(settings.eliminationPolicy().name());
		writer.name("roleKind").value(settings.roleKind().name());
		writer.endObject();
	}

	private void writeDuo(JsonWriter writer, Duo duo) {
		try {
			writer.beginObject();
			writer.name("id").value(duo.id().toString());
			writer.name("playerA").value(duo.playerA().toString());
			writer.name("playerB").value(duo.playerB().toString());
			writer.name("remainingTicks").value(duo.remainingTicks());
			writer.endObject();
		} catch (IOException failure) {
			throw new IllegalStateException("Could not encode duo", failure);
		}
	}

	private GameState readRoot(JsonReader reader) throws IOException {
		requireToken(reader, JsonToken.BEGIN_OBJECT, "$", "expected an object");
		reader.beginObject();
		Set<String> fields = new HashSet<>();
		Long schemaVersion = null;
		Long revision = null;
		SessionPhase phase = null;
		Integer sessionNumber = null;
		SessionSettings settings = null;
		List<Duo> duos = null;
		while (reader.hasNext()) {
			String name = nextField(reader, fields, "$");
			switch (name) {
				case "schemaVersion" -> schemaVersion = readLong(reader, name);
				case "revision" -> revision = readLong(reader, name);
				case "phase" -> phase = readEnum(reader, name, SessionPhase.class);
				case "sessionNumber" -> sessionNumber = readInt(reader, name);
				case "roundSettings" -> settings = readSettings(reader);
				case "duos" -> duos = readDuos(reader);
				default -> throw invalid(name, "unknown field");
			}
		}
		reader.endObject();
		if (schemaVersion != SCHEMA_VERSION) {
			throw new StateCodecException(
					StateCodecException.Kind.UNSUPPORTED_SCHEMA,
					"schemaVersion",
					"Unsupported state schema version " + schemaVersion
			);
		}
		requireFields(fields, Set.of("schemaVersion", "revision", "phase", "sessionNumber", "roundSettings", "duos"), "$");
		try {
			return GameState.create(revision, phase, sessionNumber, settings, duos);
		} catch (IllegalArgumentException | NullPointerException failure) {
			throw new StateCodecException(
					StateCodecException.Kind.INVALID_STATE,
					"$",
					"State violates domain invariants: " + failure.getMessage(),
					failure
			);
		}
	}

	private SessionSettings readSettings(JsonReader reader) throws IOException {
		String path = "roundSettings";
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
			String field = path + "." + name;
			switch (name) {
				case "initialSeconds" -> initialSeconds = readLong(reader, field);
				case "maxSeconds" -> maximumSeconds = readLong(reader, field);
				case "greenAboveSeconds" -> greenSeconds = readLong(reader, field);
				case "yellowAboveSeconds" -> yellowSeconds = readLong(reader, field);
				case "deathPenaltySeconds" -> deathPenaltySeconds = readLong(reader, field);
				case "tickOfflineDuos" -> tickOfflineDuos = readBoolean(reader, field);
				case "eliminationPolicy" -> eliminationPolicy = readEnum(reader, field, EliminationPolicy.class);
				case "roleKind" -> roleKind = readEnum(reader, field, RoleKind.class);
				default -> throw invalid(field, "unknown field");
			}
		}
		reader.endObject();
		requireFields(fields, Set.of(
				"initialSeconds", "maxSeconds", "greenAboveSeconds", "yellowAboveSeconds",
				"deathPenaltySeconds", "tickOfflineDuos", "eliminationPolicy", "roleKind"
		), path);
		try {
			return SessionSettings.fromSeconds(
					initialSeconds,
					maximumSeconds,
					greenSeconds,
					yellowSeconds,
					deathPenaltySeconds,
					tickOfflineDuos,
					eliminationPolicy,
					roleKind
			);
		} catch (IllegalArgumentException | ArithmeticException | NullPointerException failure) {
			throw new StateCodecException(
					StateCodecException.Kind.INVALID_STATE,
					path,
					"Invalid round settings: " + failure.getMessage(),
					failure
			);
		}
	}

	private List<Duo> readDuos(JsonReader reader) throws IOException {
		String path = "duos";
		requireToken(reader, JsonToken.BEGIN_ARRAY, path, "expected an array");
		reader.beginArray();
		List<Duo> duos = new ArrayList<>();
		Set<UUID> ids = new HashSet<>();
		int index = 0;
		while (reader.hasNext()) {
			String duoPath = path + "[" + index + "]";
			Duo duo = readDuo(reader, duoPath);
			if (!ids.add(duo.id())) {
				throw invalid(duoPath + ".id", "duplicate duo ID");
			}
			duos.add(duo);
			index++;
		}
		reader.endArray();
		return List.copyOf(duos);
	}

	private Duo readDuo(JsonReader reader, String path) throws IOException {
		requireToken(reader, JsonToken.BEGIN_OBJECT, path, "expected an object");
		reader.beginObject();
		Set<String> fields = new HashSet<>();
		UUID id = null;
		UUID playerA = null;
		UUID playerB = null;
		Long remainingTicks = null;
		while (reader.hasNext()) {
			String name = nextField(reader, fields, path);
			String field = path + "." + name;
			switch (name) {
				case "id" -> id = readUuid(reader, field);
				case "playerA" -> playerA = readUuid(reader, field);
				case "playerB" -> playerB = readUuid(reader, field);
				case "remainingTicks" -> remainingTicks = readLong(reader, field);
				default -> throw invalid(field, "unknown field");
			}
		}
		reader.endObject();
		requireFields(fields, Set.of("id", "playerA", "playerB", "remainingTicks"), path);
		try {
			return new Duo(id, playerA, playerB, remainingTicks);
		} catch (IllegalArgumentException | NullPointerException failure) {
			throw new StateCodecException(
					StateCodecException.Kind.INVALID_STATE,
					path,
					"Invalid duo: " + failure.getMessage(),
					failure
			);
		}
	}

	private UUID readUuid(JsonReader reader, String path) throws IOException {
		requireToken(reader, JsonToken.STRING, path, "expected a UUID string");
		String value = reader.nextString();
		if (!value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
			throw invalid(path, "expected a canonical UUID");
		}
		return UUID.fromString(value);
	}

	private long readLong(JsonReader reader, String path) throws IOException {
		requireToken(reader, JsonToken.NUMBER, path, "expected an integer number");
		String value = reader.nextString();
		try {
			return Long.parseLong(value);
		} catch (NumberFormatException failure) {
			throw invalid(path, "expected an integer in the supported range");
		}
	}

	private int readInt(JsonReader reader, String path) throws IOException {
		long value = readLong(reader, path);
		try {
			return Math.toIntExact(value);
		} catch (ArithmeticException failure) {
			throw invalid(path, "integer is outside the supported range");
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
			throw invalid(path, "unsupported value " + value);
		}
	}

	private long toSeconds(long ticks, String field) {
		if (ticks % SessionSettings.TICKS_PER_SECOND != 0) {
			throw new IllegalArgumentException(field + " must be a whole number of seconds");
		}
		return ticks / SessionSettings.TICKS_PER_SECOND;
	}

	private String nextField(JsonReader reader, Set<String> fields, String parentPath) throws IOException {
		String name = reader.nextName();
		if (!fields.add(name)) {
			throw invalid(parentPath.equals("$") ? name : parentPath + "." + name, "duplicate field");
		}
		return name;
	}

	private void requireFields(Set<String> actual, Set<String> required, String path) {
		for (String field : required) {
			if (!actual.contains(field)) {
				throw invalid(path.equals("$") ? field : path + "." + field, "missing required field");
			}
		}
	}

	private void requireToken(JsonReader reader, JsonToken expected, String path, String message) throws IOException {
		if (reader.peek() != expected) {
			throw malformed(path, message);
		}
	}

	private StateCodecException malformed(String field, String message) {
		return new StateCodecException(StateCodecException.Kind.MALFORMED, field, message);
	}

	private StateCodecException invalid(String field, String message) {
		return new StateCodecException(StateCodecException.Kind.INVALID_STATE, field, message);
	}
}
