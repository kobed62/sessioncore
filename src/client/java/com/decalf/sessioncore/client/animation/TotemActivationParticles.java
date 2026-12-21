package com.decalf.sessioncore.client.animation;

import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;

import java.util.SplittableRandom;
import java.util.UUID;

/** Emits the vanilla totem particle burst locally once for each visible reveal. */
public final class TotemActivationParticles {
	private static final int PARTICLE_COUNT = 100;
	private RevealKey emittedFor;

	public void tick(Minecraft client, AnimationManager.RenderInstance active, boolean visible) {
		if (active == null) {
			emittedFor = null;
			return;
		}
		RevealKey key = new RevealKey(active.assignmentId(), active.generation(), active.startedAt());
		if (key.equals(emittedFor)) return;
		if (!visible || client.level == null || client.player == null || !client.player.isAlive()) return;
		emittedFor = key;

		SplittableRandom random = new SplittableRandom(active.seed());
		Vec3 playerPosition = client.player.position();
		double bodyHeight = client.player.getBbHeight();
		for (int i = 0; i < PARTICLE_COUNT; i++) {
			double angle = random.nextDouble(0, Math.PI * 2);
			double radius = Math.sqrt(random.nextDouble()) * .7;
			double x = playerPosition.x + Math.cos(angle) * radius;
			double y = playerPosition.y + random.nextDouble(.15, bodyHeight + .35);
			double z = playerPosition.z + Math.sin(angle) * radius;
			client.level.addParticle(ParticleTypes.TOTEM_OF_UNDYING, x, y, z,
					random.nextDouble(-.12, .12), random.nextDouble(-.02, .16), random.nextDouble(-.12, .12));
		}
	}

	private record RevealKey(UUID assignmentId, long generation, long startedAt) { }
}
