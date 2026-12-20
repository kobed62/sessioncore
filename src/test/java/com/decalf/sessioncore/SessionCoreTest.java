package com.decalf.sessioncore;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SessionCoreTest {
	@Test
	void idUsesTheModNamespaceAndPreservesThePath() {
		var identifier = SessionCore.id("task/active");

		assertEquals(SessionCore.MOD_ID, identifier.getNamespace());
		assertEquals("task/active", identifier.getPath());
	}
}
