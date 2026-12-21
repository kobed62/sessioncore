package com.decalf.sessioncore.audit;

import com.decalf.sessioncore.application.AuditSink;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.persistence.StateCodec;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;

/** World-scoped append-only JSONL audit log. Audit failure never changes committed game state. */
public final class JsonlAuditSink implements AuditSink {
	private static final long MAX_ACTIVE_BYTES = 16L * 1024 * 1024;
	private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
	private static final StateCodec STATE_CODEC = new StateCodec();
	private final Path path;

	public JsonlAuditSink(Path worldRoot) {
		this.path = Objects.requireNonNull(worldRoot, "worldRoot").toAbsolutePath().normalize()
				.resolve("sessioncore").resolve("audit.jsonl");
	}

	public Path path() {
		return path;
	}

	@Override
	public void append(AuditEntry entry) throws IOException {
		Objects.requireNonNull(entry, "entry");
		JsonObject json = new JsonObject();
		json.addProperty("timestamp", entry.timestamp().toString());
		json.addProperty("actionId", entry.actionId().toString());
		json.addProperty("actionType", entry.actionType());
		if (entry.actorId() == null) json.add("actorId", null);
		else json.addProperty("actorId", entry.actorId().toString());
		json.addProperty("revision", entry.revision());
		json.add("before", stateTree(entry.before()));
		json.add("after", stateTree(entry.after()));
		json.addProperty("outcome", entry.outcome());
		byte[] line = (GSON.toJson(json) + "\n").getBytes(StandardCharsets.UTF_8);
		Files.createDirectories(path.getParent());
		rotateIfNeeded(line.length);
		try (FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
				StandardOpenOption.APPEND)) {
			ByteBuffer buffer = ByteBuffer.wrap(line);
			while (buffer.hasRemaining()) channel.write(buffer);
			channel.force(true);
		}
	}

	private void rotateIfNeeded(int incomingBytes) throws IOException {
		if (!Files.exists(path) || Files.size(path) == 0) return;
		if (Files.size(path) <= MAX_ACTIVE_BYTES - incomingBytes) return;
		Path rotated = path.resolveSibling(path.getFileName() + ".1");
		Files.move(path, rotated, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
	}

	private static com.google.gson.JsonElement stateTree(GameState state) {
		com.google.gson.JsonObject tree = JsonParser.parseString(STATE_CODEC.encode(Objects.requireNonNull(state, "state"))).getAsJsonObject();
		com.google.gson.JsonElement role = tree.get("roleAssignment");
		if (role != null && role.isJsonObject()) role.getAsJsonObject().remove("privateCodeword");
		return tree;
	}
}
