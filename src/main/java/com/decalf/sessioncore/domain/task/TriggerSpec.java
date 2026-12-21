package com.decalf.sessioncore.domain.task;

import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Typed, immutable trigger configuration for manual, PvP and sampled biome task evaluation. */
public sealed interface TriggerSpec permits TriggerSpec.Manual, TriggerSpec.PvpKill, TriggerSpec.VisitBiome {
	record Manual() implements TriggerSpec { }

	record PvpKill(int count) implements TriggerSpec {
		public static final int MAX_COUNT = 100_000;

		public PvpKill {
			if (count < 1 || count > MAX_COUNT) throw new IllegalArgumentException("PVP kill count is out of range");
		}
	}

	record VisitBiome(Set<String> biomeKeys) implements TriggerSpec {
		private static final Pattern BIOME_KEY = Pattern.compile("[a-z0-9_.-]+:[a-z0-9/._-]+");
		public static final int MAX_BIOMES = 64;

		public VisitBiome {
			Objects.requireNonNull(biomeKeys, "biomeKeys");
			biomeKeys = Set.copyOf(biomeKeys);
			if (biomeKeys.isEmpty() || biomeKeys.size() > MAX_BIOMES) {
				throw new IllegalArgumentException("Biome keys must contain between 1 and " + MAX_BIOMES + " values");
			}
			if (biomeKeys.stream().anyMatch(key -> key == null || !BIOME_KEY.matcher(key).matches())) {
				throw new IllegalArgumentException("Biome keys must be valid namespaced identifiers");
			}
		}
	}
}
