package com.decalf.sessioncore.persistence;

import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.EliminationPolicy;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.Notice;
import com.decalf.sessioncore.domain.PendingPartnerDeath;
import com.decalf.sessioncore.domain.RoleKind;
import com.decalf.sessioncore.domain.RoleAssignment;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.SessionSettings;
import com.decalf.sessioncore.domain.task.TaskAssignment;
import com.decalf.sessioncore.domain.task.TaskDefinition;
import com.decalf.sessioncore.domain.task.TaskStatus;
import com.decalf.sessioncore.domain.task.TriggerSpec;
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
import java.util.Map;
import java.util.HashMap;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class StateCodec {
	public static final int SCHEMA_VERSION = 5;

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
			writer.name("taskAssignments").beginArray();
			state.taskAssignmentsByDuo().values().stream()
					.sorted(Comparator.comparing(assignment -> assignment.duoId().toString()))
					.forEach(assignment -> writeTaskAssignment(writer, assignment));
			writer.endArray();
			writer.name("noticesByPlayer").beginObject();
			state.noticesByPlayer().entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.comparing(UUID::toString)))
					.forEach(entry -> {
						try {
							writer.name(entry.getKey().toString()).beginArray();
							for (Notice notice : entry.getValue()) writeNotice(writer, notice);
							writer.endArray();
						} catch (IOException failure) {
							throw new IllegalStateException("Could not encode notice backlog", failure);
						}
					});
			writer.endObject();
			writer.name("pendingPartnerDeaths").beginArray();
			state.pendingPartnerDeaths().values().stream()
					.sorted(Comparator.comparing(marker -> marker.targetId().toString()))
					.forEach(marker -> writePendingDeath(writer, marker));
			writer.endArray();
			writer.name("roleAssignment");
			if (state.roleAssignment() == null) writer.nullValue();
			else {
				RoleAssignment role = state.roleAssignment();
				writer.beginObject();
				writer.name("id").value(role.id().toString());
				writer.name("sessionNumber").value(role.sessionNumber());
				if (role.boogeymanId() == null) writer.name("boogeymanId").nullValue();
				else writer.name("boogeymanId").value(role.boogeymanId().toString());
				writer.name("societyMembers").beginArray();
				role.societyMemberIds().stream().sorted(Comparator.comparing(UUID::toString)).forEach(member -> { try { writer.value(member.toString()); } catch (IOException e) { throw new IllegalStateException(e); } });
				writer.endArray();
				writer.name("participants").beginArray();
				role.participantIds().stream().sorted(Comparator.comparing(UUID::toString)).forEach(member -> { try { writer.value(member.toString()); } catch (IOException e) { throw new IllegalStateException(e); } });
				writer.endArray();
				writer.name("societyCodeword").value(role.societyCodeword());
				writer.endObject();
			}
			writer.endObject();
			writer.flush();
		} catch (IOException failure) {
			throw new IllegalStateException("Could not encode game state", failure);
		}
		return output.toString();
	}

	private void writeNotice(JsonWriter writer, Notice notice) throws IOException {
		writer.beginObject();
		writer.name("id").value(notice.id().toString());
		writer.name("recipientId").value(notice.recipientId().toString());
		writer.name("eventId").value(notice.eventId().toString());
		writer.name("sessionNumber").value(notice.sessionNumber());
		writer.name("kind").value(notice.kind().name());
		writer.name("victimId");
		if (notice.victimId().isPresent()) writer.value(notice.victimId().orElseThrow().toString()); else writer.nullValue();
		writer.name("cause");
		if (notice.cause().isPresent()) writer.value(notice.cause().orElseThrow().name()); else writer.nullValue();
		writer.name("penaltyTicks").value(notice.penaltyTicks());
		writer.name("balanceBeforeTicks").value(notice.balanceBeforeTicks());
		writer.name("balanceAfterTicks").value(notice.balanceAfterTicks());
		writer.name("omittedCount").value(notice.omittedCount());
		writer.endObject();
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

	private void writePendingDeath(JsonWriter writer, PendingPartnerDeath marker) {
		try {
			writer.beginObject();
			writer.name("eventId").value(marker.eventId().toString());
			writer.name("duoId").value(marker.duoId().toString());
			writer.name("victimId").value(marker.victimId().toString());
			writer.name("targetId").value(marker.targetId().toString());
			writer.endObject();
		} catch (IOException failure) {
			throw new IllegalStateException("Could not encode pending partner death", failure);
		}
	}

	private void writeTaskAssignment(JsonWriter writer, TaskAssignment assignment) {
		try {
			writer.beginObject();
			writer.name("id").value(assignment.id().toString());
			writer.name("duoId").value(assignment.duoId().toString());
			writer.name("sessionNumber").value(assignment.sessionNumber());
			writer.name("definition");
			writeTaskDefinition(writer, assignment.definition());
			writer.name("status").value(assignment.status().name());
			writer.name("progress").value(assignment.progress());
			writer.endObject();
		} catch (IOException failure) {
			throw new IllegalStateException("Could not encode task assignment", failure);
		}
	}

	private void writeTaskDefinition(JsonWriter writer, TaskDefinition definition) throws IOException {
		writer.beginObject();
		writer.name("id").value(definition.id());
		writer.name("title").value(definition.title());
		writer.name("description").value(definition.description());
		writer.name("trigger").beginObject();
		if (definition.trigger() instanceof TriggerSpec.Manual) {
			writer.name("type").value("MANUAL");
		} else if (definition.trigger() instanceof TriggerSpec.PvpKill pvp) {
			writer.name("type").value("PVP_KILL");
			writer.name("count").value(pvp.count());
		} else if (definition.trigger() instanceof TriggerSpec.VisitBiome visitBiome) {
			writer.name("type").value("VISIT_BIOME");
			writer.name("biomes").beginArray();
			for (String key : visitBiome.biomeKeys().stream().sorted().toList()) writer.value(key);
			writer.endArray();
		} else {
			throw new IllegalArgumentException("Unsupported task trigger " + definition.trigger().getClass().getName());
		}
		writer.endObject();
		writer.name("rewardSeconds").value(definition.rewardSeconds());
		writer.name("penaltySeconds").value(definition.penaltySeconds());
		writer.endObject();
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
		Map<UUID, List<Notice>> notices = null;
		Map<UUID, PendingPartnerDeath> pendingDeaths = null;
		Map<UUID, TaskAssignment> taskAssignments = null;
		RoleAssignment role = null;
		boolean roleFieldSeen = false;
		while (reader.hasNext()) {
			String name = nextField(reader, fields, "$");
			switch (name) {
				case "schemaVersion" -> schemaVersion = readLong(reader, name);
				case "revision" -> revision = readLong(reader, name);
				case "phase" -> phase = readEnum(reader, name, SessionPhase.class);
				case "sessionNumber" -> sessionNumber = readInt(reader, name);
				case "roundSettings" -> settings = readSettings(reader);
				case "duos" -> duos = readDuos(reader);
				case "taskAssignments" -> taskAssignments = readTaskAssignments(reader);
				case "roleAssignment" -> { roleFieldSeen = true; role = readRoleAssignment(reader); }
				case "noticesByPlayer" -> notices = readNotices(reader);
				case "pendingPartnerDeaths" -> pendingDeaths = readPendingDeaths(reader);
				default -> throw invalid(name, "unknown field");
			}
		}
		reader.endObject();
		if (schemaVersion != 1 && schemaVersion != 2 && schemaVersion != 3 && schemaVersion != 4 && schemaVersion != SCHEMA_VERSION) {
			throw new StateCodecException(
					StateCodecException.Kind.UNSUPPORTED_SCHEMA,
					"schemaVersion",
					"Unsupported state schema version " + schemaVersion
			);
		}
		requireFields(fields, Set.of("schemaVersion", "revision", "phase", "sessionNumber", "roundSettings", "duos"), "$");
		if (schemaVersion >= 2 && notices == null) throw invalid("noticesByPlayer", "missing required field");
		if (schemaVersion >= 3 && pendingDeaths == null) throw invalid("pendingPartnerDeaths", "missing required field");
		if (schemaVersion >= 4 && taskAssignments == null) throw invalid("taskAssignments", "missing required field");
		if (schemaVersion == SCHEMA_VERSION && !roleFieldSeen) throw invalid("roleAssignment", "missing required field");
		try {
			return GameState.create(revision, phase, sessionNumber, settings, duos,
					taskAssignments == null ? Map.of() : taskAssignments,
					notices == null ? Map.of() : notices, pendingDeaths == null ? Map.of() : pendingDeaths, role);
		} catch (IllegalArgumentException | NullPointerException failure) {
			throw new StateCodecException(
					StateCodecException.Kind.INVALID_STATE,
					"$",
					"State violates domain invariants: " + failure.getMessage(),
					failure
			);
		}
	}

	private Map<UUID, TaskAssignment> readTaskAssignments(JsonReader reader) throws IOException {
		String path = "taskAssignments";
		requireToken(reader, JsonToken.BEGIN_ARRAY, path, "expected an array");
		reader.beginArray();
		Map<UUID, TaskAssignment> assignments = new HashMap<>();
		Set<UUID> assignmentIds = new HashSet<>();
		int index = 0;
		while (reader.hasNext()) {
			String itemPath = path + "[" + index++ + "]";
			requireToken(reader, JsonToken.BEGIN_OBJECT, itemPath, "expected an object");
			reader.beginObject();
			Set<String> fields = new HashSet<>();
			UUID id = null, duoId = null;
			Integer sessionNumber = null;
			TaskDefinition definition = null;
			TaskStatus status = null;
			Long progress = null;
			while (reader.hasNext()) {
				String name = nextField(reader, fields, itemPath);
				String field = itemPath + "." + name;
				switch (name) {
					case "id" -> id = readUuid(reader, field);
					case "duoId" -> duoId = readUuid(reader, field);
					case "sessionNumber" -> sessionNumber = readInt(reader, field);
					case "definition" -> definition = readTaskDefinition(reader, field);
					case "status" -> status = readEnum(reader, field, TaskStatus.class);
					case "progress" -> progress = readLong(reader, field);
					default -> throw invalid(field, "unknown field");
				}
			}
			reader.endObject();
			requireFields(fields, Set.of("id", "duoId", "sessionNumber", "definition", "status", "progress"), itemPath);
			try {
				TaskAssignment assignment = new TaskAssignment(id, duoId, sessionNumber, definition, status, progress);
				if (assignments.putIfAbsent(duoId, assignment) != null) throw invalid(itemPath + ".duoId", "duplicate duo assignment");
				if (!assignmentIds.add(id)) throw invalid(itemPath + ".id", "duplicate assignment ID");
			} catch (IllegalArgumentException | NullPointerException failure) {
				throw new StateCodecException(StateCodecException.Kind.INVALID_STATE, itemPath,
						"Invalid task assignment: " + failure.getMessage(), failure);
			}
		}
		reader.endArray();
		return Map.copyOf(assignments);
	}

	private RoleAssignment readRoleAssignment(JsonReader reader) throws IOException {
		if (reader.peek() == JsonToken.NULL) { reader.nextNull(); return null; }
		String path = "roleAssignment";
		requireToken(reader, JsonToken.BEGIN_OBJECT, path, "expected an object or null");
		reader.beginObject();
		Set<String> fields = new HashSet<>();
		UUID id = null;
		Integer session = null;
		RoleKind kind = null;
		List<String> memberStrings = null;
		String codeword = null;
		String boogeymanString = null;
		List<String> societyStrings = null;
		List<String> participantStrings = null;
		String societyCodeword = null;
		while (reader.hasNext()) {
			String name = nextField(reader, fields, path);
			switch (name) {
				case "id" -> id = readUuid(reader, path + ".id");
				case "sessionNumber" -> session = readInt(reader, path + ".sessionNumber");
				case "kind" -> kind = readEnum(reader, path + ".kind", RoleKind.class);
				case "members" -> memberStrings = readStringArray(reader, path + ".members");
				case "privateCodeword" -> codeword = readString(reader, path + ".privateCodeword");
				case "boogeymanId" -> boogeymanString = reader.peek() == JsonToken.NULL ? readNull(reader) : readString(reader, path + ".boogeymanId");
				case "societyMembers" -> societyStrings = readStringArray(reader, path + ".societyMembers");
				case "participants" -> participantStrings = readStringArray(reader, path + ".participants");
				case "societyCodeword" -> societyCodeword = readString(reader, path + ".societyCodeword");
				default -> throw invalid(path + "." + name, "unknown field");
			}
		}
		reader.endObject();
		try {
			if (fields.contains("kind")) {
				requireFields(fields, Set.of("id", "sessionNumber", "kind", "members", "privateCodeword"), path);
				Set<UUID> members = parseUuidSet(memberStrings, path + ".members");
				Set<UUID> participants = members;
				return kind == RoleKind.BOOGEYMAN
						? new RoleAssignment(id, session, members.iterator().next(), Set.of(), participants, "")
						: new RoleAssignment(id, session, null, members, participants, codeword);
			}
			requireFields(fields, Set.of("id", "sessionNumber", "boogeymanId", "societyMembers", "participants", "societyCodeword"), path);
			return new RoleAssignment(id, session, boogeymanString == null ? null : UUID.fromString(boogeymanString),
					parseUuidSet(societyStrings, path + ".societyMembers"), parseUuidSet(participantStrings, path + ".participants"), societyCodeword);
		} catch (IllegalArgumentException | NullPointerException failure) {
			throw new StateCodecException(StateCodecException.Kind.INVALID_STATE, path, "Invalid role assignment: " + failure.getMessage(), failure);
		}
	}

	private static String readNull(JsonReader reader) throws IOException {
		reader.nextNull();
		return null;
	}

	private Set<UUID> parseUuidSet(List<String> values, String path) {
		return values.stream().map(value -> {
			try { return UUID.fromString(value); } catch (IllegalArgumentException failure) { throw invalid(path, "invalid UUID"); }
		}).collect(java.util.stream.Collectors.toSet());
	}

	private TaskDefinition readTaskDefinition(JsonReader reader, String path) throws IOException {
		requireToken(reader, JsonToken.BEGIN_OBJECT, path, "expected an object");
		reader.beginObject();
		Set<String> fields = new HashSet<>();
		String id = null, title = null, description = null;
		TriggerSpec trigger = null;
		Long rewardSeconds = null, penaltySeconds = null;
		while (reader.hasNext()) {
			String name = nextField(reader, fields, path);
			String field = path + "." + name;
			switch (name) {
				case "id" -> id = readString(reader, field);
				case "title" -> title = readString(reader, field);
				case "description" -> description = readString(reader, field);
				case "trigger" -> trigger = readTaskTrigger(reader, field);
				case "rewardSeconds" -> rewardSeconds = readLong(reader, field);
				case "penaltySeconds" -> penaltySeconds = readLong(reader, field);
				default -> throw invalid(field, "unknown field");
			}
		}
		reader.endObject();
		requireFields(fields, Set.of("id", "title", "description", "trigger", "rewardSeconds", "penaltySeconds"), path);
		try {
			return new TaskDefinition(id, title, description, trigger, rewardSeconds, penaltySeconds);
		} catch (IllegalArgumentException | NullPointerException failure) {
			throw new StateCodecException(StateCodecException.Kind.INVALID_STATE, path,
					"Invalid task definition: " + failure.getMessage(), failure);
		}
	}

	private TriggerSpec readTaskTrigger(JsonReader reader, String path) throws IOException {
		requireToken(reader, JsonToken.BEGIN_OBJECT, path, "expected an object");
		reader.beginObject();
		Set<String> fields = new HashSet<>();
		String type = null;
		Integer count = null;
		List<String> biomes = null;
		while (reader.hasNext()) {
			String name = nextField(reader, fields, path);
			switch (name) {
				case "type" -> type = readString(reader, path + ".type");
				case "count" -> count = readInt(reader, path + ".count");
				case "biomes" -> biomes = readStringArray(reader, path + ".biomes");
				default -> throw invalid(path + "." + name, "unknown field");
			}
		}
		reader.endObject();
		if (type == null) throw invalid(path + ".type", "missing required field");
		try {
			return switch (type) {
				case "MANUAL" -> {
				requireExactFields(fields, Set.of("type"), path);
				yield new TriggerSpec.Manual();
			}
				case "PVP_KILL" -> {
				requireExactFields(fields, Set.of("type", "count"), path);
				if (count == null) throw invalid(path + ".count", "missing required field");
				yield new TriggerSpec.PvpKill(count);
				}
				case "VISIT_BIOME" -> {
				requireExactFields(fields, Set.of("type", "biomes"), path);
				if (biomes == null) throw invalid(path + ".biomes", "missing required field");
				yield new TriggerSpec.VisitBiome(Set.copyOf(biomes));
				}
				default -> throw invalid(path + ".type", "unsupported trigger type " + type);
			};
		} catch (IllegalArgumentException | NullPointerException failure) {
			throw new StateCodecException(StateCodecException.Kind.INVALID_STATE, path,
					"Invalid task trigger: " + failure.getMessage(), failure);
		}
	}

	private List<String> readStringArray(JsonReader reader, String path) throws IOException {
		requireToken(reader, JsonToken.BEGIN_ARRAY, path, "expected an array");
		reader.beginArray();
		List<String> values = new ArrayList<>();
		while (reader.hasNext()) values.add(readString(reader, path + "[" + values.size() + "]"));
		reader.endArray();
		return List.copyOf(values);
	}

	private String readString(JsonReader reader, String path) throws IOException {
		requireToken(reader, JsonToken.STRING, path, "expected a string");
		return reader.nextString();
	}

	private void requireExactFields(Set<String> actual, Set<String> expected, String path) {
		requireFields(actual, expected, path);
		for (String field : actual) if (!expected.contains(field)) throw invalid(path + "." + field, "unknown field for trigger type");
	}

	private Map<UUID, PendingPartnerDeath> readPendingDeaths(JsonReader reader) throws IOException {
		String path = "pendingPartnerDeaths";
		requireToken(reader, JsonToken.BEGIN_ARRAY, path, "expected an array");
		reader.beginArray();
		Map<UUID, PendingPartnerDeath> result = new HashMap<>();
		int index = 0;
		while (reader.hasNext()) {
			String itemPath = path + "[" + index++ + "]";
			requireToken(reader, JsonToken.BEGIN_OBJECT, itemPath, "expected an object");
			reader.beginObject();
			Set<String> fields = new HashSet<>();
			UUID eventId = null, duoId = null, victimId = null, targetId = null;
			while (reader.hasNext()) {
				String name = nextField(reader, fields, itemPath);
				switch (name) {
					case "eventId" -> eventId = readUuid(reader, itemPath + ".eventId");
					case "duoId" -> duoId = readUuid(reader, itemPath + ".duoId");
					case "victimId" -> victimId = readUuid(reader, itemPath + ".victimId");
					case "targetId" -> targetId = readUuid(reader, itemPath + ".targetId");
					default -> throw invalid(itemPath + "." + name, "unknown field");
				}
			}
			reader.endObject();
			requireFields(fields, Set.of("eventId", "duoId", "victimId", "targetId"), itemPath);
			try {
				PendingPartnerDeath marker = new PendingPartnerDeath(eventId, duoId, victimId, targetId);
				if (result.putIfAbsent(targetId, marker) != null) throw invalid(itemPath + ".targetId", "duplicate pending target");
			} catch (IllegalArgumentException | NullPointerException failure) {
				throw new StateCodecException(StateCodecException.Kind.INVALID_STATE, itemPath,
						"Invalid pending partner death: " + failure.getMessage(), failure);
			}
		}
		reader.endArray();
		return Map.copyOf(result);
	}

	private Map<UUID, List<Notice>> readNotices(JsonReader reader) throws IOException {
		String path = "noticesByPlayer";
		requireToken(reader, JsonToken.BEGIN_OBJECT, path, "expected an object");
		reader.beginObject();
		Set<String> fields = new HashSet<>();
		Map<UUID, List<Notice>> notices = new HashMap<>();
		while (reader.hasNext()) {
			String key = nextField(reader, fields, path);
			UUID recipient = parseUuid(key, path + "." + key);
			requireToken(reader, JsonToken.BEGIN_ARRAY, path + "." + key, "expected an array");
			reader.beginArray();
			List<Notice> backlog = new ArrayList<>();
			int index = 0;
			while (reader.hasNext()) backlog.add(readNotice(reader, recipient, path + "." + key + "[" + index++ + "]"));
			reader.endArray();
			if (backlog.isEmpty()) throw invalid(path + "." + key, "empty backlog must be omitted");
			notices.put(recipient, List.copyOf(backlog));
		}
		reader.endObject();
		return Map.copyOf(notices);
	}

	private Notice readNotice(JsonReader reader, UUID recipient, String path) throws IOException {
		requireToken(reader, JsonToken.BEGIN_OBJECT, path, "expected an object");
		reader.beginObject();
		Set<String> fields = new HashSet<>();
		UUID id = null;
		UUID recipientId = null;
		UUID eventId = null;
		Integer sessionNumber = null;
		Notice.Kind kind = null;
		Optional<UUID> victimId = null;
		Optional<com.decalf.sessioncore.domain.GameAction.DeathCause> cause = null;
		Long penalty = null;
		Long before = null;
		Long after = null;
		Long omitted = null;
		while (reader.hasNext()) {
			String name = nextField(reader, fields, path);
			String field = path + "." + name;
			switch (name) {
				case "id" -> id = readUuid(reader, field);
				case "recipientId" -> recipientId = readUuid(reader, field);
				case "eventId" -> eventId = readUuid(reader, field);
				case "sessionNumber" -> sessionNumber = readInt(reader, field);
				case "kind" -> kind = readEnum(reader, field, Notice.Kind.class);
				case "victimId" -> victimId = readOptionalUuid(reader, field);
				case "cause" -> cause = readOptionalEnum(reader, field, com.decalf.sessioncore.domain.GameAction.DeathCause.class);
				case "penaltyTicks" -> penalty = readLong(reader, field);
				case "balanceBeforeTicks" -> before = readLong(reader, field);
				case "balanceAfterTicks" -> after = readLong(reader, field);
				case "omittedCount" -> omitted = readLong(reader, field);
				default -> throw invalid(field, "unknown field");
			}
		}
		reader.endObject();
		requireFields(fields, Set.of("id", "recipientId", "eventId", "sessionNumber", "kind", "victimId", "cause",
				"penaltyTicks", "balanceBeforeTicks", "balanceAfterTicks", "omittedCount"), path);
		try {
			if (!recipient.equals(recipientId)) throw new IllegalArgumentException("recipient does not match backlog key");
			return new Notice(id, recipientId, eventId, sessionNumber, kind, victimId, cause, penalty, before, after, omitted);
		} catch (IllegalArgumentException | NullPointerException failure) {
			throw new StateCodecException(StateCodecException.Kind.INVALID_STATE, path,
					"Invalid notice: " + failure.getMessage(), failure);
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
		return parseUuid(reader.nextString(), path);
	}

	private Optional<UUID> readOptionalUuid(JsonReader reader, String path) throws IOException {
		if (reader.peek() == JsonToken.NULL) {
			reader.nextNull();
			return Optional.empty();
		}
		return Optional.of(readUuid(reader, path));
	}

	private UUID parseUuid(String value, String path) {
		if (!value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
			throw invalid(path, "expected a canonical UUID");
		}
		return UUID.fromString(value);
	}

	private <E extends Enum<E>> Optional<E> readOptionalEnum(JsonReader reader, String path, Class<E> enumType) throws IOException {
		if (reader.peek() == JsonToken.NULL) {
			reader.nextNull();
			return Optional.empty();
		}
		return Optional.of(readEnum(reader, path, enumType));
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
