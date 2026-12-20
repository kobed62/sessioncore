package com.decalf.sessioncore.audit;

import com.decalf.sessioncore.application.AuditSink;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.SessionSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonlAuditSinkTest {
	@TempDir Path tempDir;

	@Test
	void appendsWorldScopedJsonLinesCorrelatedToCommittedRevisions() throws Exception {
		JsonlAuditSink sink = new JsonlAuditSink(tempDir);
		GameState before = GameState.empty(SessionSettings.defaults());
		UUID actionId = UUID.randomUUID();
		UUID actorId = UUID.randomUUID();
		sink.append(new AuditSink.AuditEntry(Instant.parse("2026-12-20T12:00:00Z"), actionId,
				"StartSession", actorId, 1, before, before, "ACCEPTED"));
		sink.append(new AuditSink.AuditEntry(Instant.parse("2026-12-20T12:00:01Z"), UUID.randomUUID(),
				"PauseSession", actorId, 2, before, before, "ACCEPTED"));

		assertEquals(tempDir.resolve("sessioncore/audit.jsonl"), sink.path());
		var lines = Files.readAllLines(sink.path());
		assertEquals(2, lines.size());
		assertTrue(lines.getFirst().contains(actionId.toString()));
		assertTrue(lines.getFirst().contains("\"revision\":1"));
		assertTrue(lines.get(1).contains("\"revision\":2"));
	}
}
