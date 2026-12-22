package com.decalf.sessioncore.audit;

import com.decalf.sessioncore.application.AuditSink;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonlAuditSinkTest {
	@TempDir Path tempDir;

	@Test
	void appendsCompactSemanticJsonLinesCorrelatedToCommittedRevisions() throws Exception {
		JsonlAuditSink sink = new JsonlAuditSink(tempDir);
		UUID actionId = UUID.randomUUID();
		UUID actorId = UUID.randomUUID();
		sink.append(new AuditSink.AuditEntry(Instant.parse("2026-12-20T12:00:00Z"), actionId,
				"DUO_TIME_CHANGED", actorId, 1, "COMMITTED", Map.of("previousTicks", 72000L, "newTicks", 64800L)));
		sink.append(new AuditSink.AuditEntry(Instant.parse("2026-12-20T12:00:01Z"), UUID.randomUUID(),
				"SESSION_PAUSED", actorId, 2, "COMMITTED", Map.of("sessionNumber", 1)));

		assertEquals(tempDir.resolve("sessioncore/audit.jsonl"), sink.path());
		var lines = Files.readAllLines(sink.path());
		assertEquals(2, lines.size());
		assertTrue(lines.getFirst().contains(actionId.toString()));
		assertTrue(lines.getFirst().contains("\"ts\":\"2026-12-20T12:00:00Z\""));
		assertTrue(lines.getFirst().contains("\"action\":\"DUO_TIME_CHANGED\""));
		assertTrue(lines.getFirst().contains("\"previousTicks\":72000"));
		assertFalse(lines.getFirst().contains("\"before\""));
		assertFalse(lines.getFirst().contains("\"after\""));
		assertTrue(lines.get(1).contains("\"revision\":2"));
	}

	@Test
	void keepsOnlyOneRotatedAuditFileAtTheSizeBound() throws Exception {
		JsonlAuditSink sink = new JsonlAuditSink(tempDir);
		String oversizedAction = "X".repeat(16 * 1024 * 1024);
		sink.append(new AuditSink.AuditEntry(Instant.parse("2026-12-20T12:00:00Z"), UUID.randomUUID(),
				oversizedAction, null, 1, "COMMITTED", Map.of()));
		sink.append(new AuditSink.AuditEntry(Instant.parse("2026-12-20T12:00:01Z"), UUID.randomUUID(),
				"SESSION_PAUSED", null, 2, "COMMITTED", Map.of()));

		Path rotated = sink.path().resolveSibling("audit.jsonl.1");
		assertTrue(Files.exists(rotated));
		assertTrue(Files.readString(rotated).contains(oversizedAction));
		assertTrue(Files.readString(sink.path()).contains("\"action\":\"SESSION_PAUSED\""));
		assertFalse(Files.exists(sink.path().resolveSibling("audit.jsonl.2")));
	}

	@Test
	void roleAuditDetailsCanContainCountsButNotMembershipsOrCodeword() throws Exception {
		JsonlAuditSink sink = new JsonlAuditSink(tempDir);
		String codeword = "private-society-codeword";
		UUID societyMember = UUID.randomUUID();
		sink.append(new AuditSink.AuditEntry(Instant.parse("2026-12-20T12:00:00Z"), UUID.randomUUID(),
				"ROLES_DISTRIBUTED", null, 3, "COMMITTED", Map.of("sessionNumber", 1, "roleCount", 8)));

		String line = Files.readString(sink.path());
		assertTrue(line.contains("\"roleCount\":8"));
		assertTrue(line.contains("\"sessionNumber\":1"));
		assertFalse(line.contains(codeword));
		assertFalse(line.contains(societyMember.toString()));
		assertFalse(line.contains("societyMembers"));
	}
}
