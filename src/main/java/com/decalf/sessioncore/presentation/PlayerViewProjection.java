package com.decalf.sessioncore.presentation;

import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.LifeTier;
import com.decalf.sessioncore.domain.LifeTierRules;
import com.decalf.sessioncore.domain.SessionPhase;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/** Read-only public and player-private views derived from authoritative state. */
public final class PlayerViewProjection {
	private PlayerViewProjection() { }

	public static Optional<PublicPlayerView> publicView(GameState state, UUID playerId) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(playerId, "playerId");
		return findDuo(state, playerId).map(duo -> new PublicPlayerView(
				LifeTierRules.derive(duo.remainingTicks(), state.settings())));
	}

	public static PrivatePlayerView privateView(GameState state, UUID playerId, boolean faulted) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(playerId, "playerId");
		Optional<Duo> duo = findDuo(state, playerId);
		if (duo.isEmpty()) {
			return new PrivatePlayerView(OptionalLong.empty(), Optional.empty(), state.phase(), faulted);
		}
		Duo value = duo.orElseThrow();
		return new PrivatePlayerView(OptionalLong.of(value.remainingTicks()),
				Optional.of(LifeTierRules.derive(value.remainingTicks(), state.settings())), state.phase(), faulted);
	}

	private static Optional<Duo> findDuo(GameState state, UUID playerId) {
		return state.duos().values().stream()
				.filter(duo -> duo.playerA().equals(playerId) || duo.playerB().equals(playerId)).findFirst();
	}

	public record PublicPlayerView(LifeTier tier) {
		public PublicPlayerView { Objects.requireNonNull(tier, "tier"); }
	}

	public record PrivatePlayerView(OptionalLong remainingTicks, Optional<LifeTier> tier,
			SessionPhase phase, boolean faulted) {
		public PrivatePlayerView {
			Objects.requireNonNull(remainingTicks, "remainingTicks");
			Objects.requireNonNull(tier, "tier");
			Objects.requireNonNull(phase, "phase");
			if (remainingTicks.isPresent() != tier.isPresent()) {
				throw new IllegalArgumentException("Time and tier must both be present or absent");
			}
		}
	}
}
