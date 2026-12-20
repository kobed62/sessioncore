package com.decalf.sessioncore.fabric;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ForcedDeathScopeTest {
	@Test
	void suppressesOnlyTheTargetAndOnlyDuringTheSynchronousScope() {
		ForcedDeathScope scope = new ForcedDeathScope();
		UUID target = UUID.randomUUID();
		UUID other = UUID.randomUUID();
		assertFalse(scope.suppress(target));
		boolean callbackObserved = scope.run(target, () -> {
			assertFalse(scope.suppress(other));
			assertTrue(scope.suppress(target));
		});
		assertTrue(callbackObserved);
		assertFalse(scope.isActive());
		assertFalse(scope.suppress(target));
	}

	@Test
	void clearsScopeEvenWhenForcedDeathThrows() {
		ForcedDeathScope scope = new ForcedDeathScope();
		UUID target = UUID.randomUUID();
		IllegalStateException failure = assertThrows(IllegalStateException.class,
				() -> scope.run(target, () -> { throw new IllegalStateException("injected"); }));
		assertEquals("injected", failure.getMessage());
		assertFalse(scope.isActive());
		assertFalse(scope.suppress(target));
	}

	@Test
	void failsClosedOnNestedForcedDeathScope() {
		ForcedDeathScope scope = new ForcedDeathScope();
		UUID first = UUID.randomUUID();
		UUID second = UUID.randomUUID();
		assertThrows(IllegalStateException.class, () -> scope.run(first, () -> scope.run(second, () -> { })));
		assertFalse(scope.isActive());
	}
}
