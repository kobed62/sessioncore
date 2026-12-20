package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.domain.GameAction;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.server.level.ServerPlayer;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Converts Minecraft's damage source into bounded domain facts without guessing an attacker. */
final class DeathObservationNormalizer {
	private DeathObservationNormalizer() { }

	static NormalizedDeath normalize(DamageSource source) {
		Objects.requireNonNull(source, "source");
		Entity direct = source.getDirectEntity();
		Entity attacker = source.getEntity();
		Optional<UUID> creditedPlayer = Optional.empty();
		GameAction.DeathCause cause;
		if (direct instanceof Projectile projectile) {
			cause = GameAction.DeathCause.PROJECTILE;
			if (projectile.getOwner() instanceof ServerPlayer owner) creditedPlayer = Optional.of(owner.getUUID());
		} else if (direct instanceof ServerPlayer player && attacker == player) {
			cause = GameAction.DeathCause.PLAYER;
			creditedPlayer = Optional.of(player.getUUID());
		} else {
			cause = classifyEnvironment(source);
		}
		return new NormalizedDeath(cause, creditedPlayer);
	}

	private static GameAction.DeathCause classifyEnvironment(DamageSource source) {
		if (source.is(DamageTypes.FALL) || source.is(DamageTypes.FLY_INTO_WALL)) return GameAction.DeathCause.FALL;
		if (source.is(DamageTypes.DROWN)) return GameAction.DeathCause.DROWNING;
		if (source.is(DamageTypes.IN_FIRE) || source.is(DamageTypes.ON_FIRE) || source.is(DamageTypes.CAMPFIRE)
				|| source.is(DamageTypes.LAVA) || source.is(DamageTypes.HOT_FLOOR)) return GameAction.DeathCause.FIRE;
		if (source.is(DamageTypes.FELL_OUT_OF_WORLD) || source.is(DamageTypes.OUTSIDE_BORDER)) return GameAction.DeathCause.VOID;
		if (source.is(DamageTypes.EXPLOSION) || source.is(DamageTypes.PLAYER_EXPLOSION)) return GameAction.DeathCause.EXPLOSION;
		return GameAction.DeathCause.OTHER;
	}

	record NormalizedDeath(GameAction.DeathCause cause, Optional<UUID> creditedPlayerId) {
		NormalizedDeath {
			Objects.requireNonNull(cause, "cause");
			Objects.requireNonNull(creditedPlayerId, "creditedPlayerId");
		}
	}
}
