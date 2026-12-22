package com.decalf.sessioncore.audit;

import com.decalf.sessioncore.application.AuditSink;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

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
		json.addProperty("ts", entry.timestamp().toString());
		json.addProperty("actionId", entry.actionId().toString());
		json.addProperty("action", entry.action());
		if (entry.actorId() == null) json.add("actor", null);
		else json.addProperty("actor", entry.actorId().toString());
		json.addProperty("revision", entry.revision());
		json.addProperty("outcome", entry.outcome());
		JsonObject details = new JsonObject();
		entry.details().forEach((key, value) -> {
			if (value instanceof String text) details.addProperty(key, text);
			else if (value instanceof Number number) details.addProperty(key, number);
			else if (value instanceof Boolean bool) details.addProperty(key, bool);
		});
		json.add("details", details);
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

}
