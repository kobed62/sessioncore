package com.decalf.sessioncore.client.animation;

import com.decalf.sessioncore.client.audio.PresentationSoundPlayer;
import com.decalf.sessioncore.fabric.network.TaskPresentationPayloadV1;
import com.decalf.sessioncore.fabric.network.PresentationSoundPayloadV1;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.UUID;

/** Client-thread scheduler for native item activation and bounded particle emission. */
public final class AnimationManager {
	private static final long WAIT_LIMIT = 2_000_000_000L;
	private static final long ACTIVATION_DURATION = 40L * 50_000_000L;
	private long generation;
	private long highestSequence;
	private UUID activeId;
	private Pending pending;
	private long worldEpoch;
	private Object lastLevel;
	private Object lastPlayer;
	private boolean wasAlive = true;
	private volatile RenderInstance renderInstance;
	private final PresentationSoundPlayer sounds;

	public AnimationManager(PresentationSoundPlayer sounds) {
		this.sounds = java.util.Objects.requireNonNull(sounds, "sounds");
	}

	public void newConnection(long newGeneration) {
		generation = newGeneration;
		highestSequence = 0;
		clearVisuals();
		lastLevel = null;
		lastPlayer = null;
	}

	public void disconnect(long eventGeneration) {
		if (eventGeneration != generation) return;
		clearVisuals();
		highestSequence = 0;
		generation++;
	}

	public void receive(TaskPresentationPayloadV1 payload, long eventGeneration, long now, boolean ready) {
		if (eventGeneration != generation || payload.sequence() <= highestSequence) return;
		highestSequence = payload.sequence();
		if (payload.operation() == TaskPresentationPayloadV1.Operation.CANCEL) {
			if (payload.assignmentId().equals(activeId)) clearActive(true);
			if (pending != null && pending.id.equals(payload.assignmentId())) pending = null;
			return;
		}
		clearVisuals();
		long seed = payload.assignmentId().getMostSignificantBits() ^ payload.assignmentId().getLeastSignificantBits();
		if (ready) start(payload.assignmentId(), seed, now, Minecraft.getInstance());
		else pending = new Pending(payload.assignmentId(), seed, now + WAIT_LIMIT);
	}

	public void tickClientLifecycle(Minecraft client) {
		long now = System.nanoTime();
		boolean alive = client.player != null && client.player.isAlive();
		Object level = client.level;
		Object player = client.player;
		if ((lastLevel != null && level != lastLevel) || (lastPlayer != null && player != lastPlayer)
				|| (wasAlive && !alive)) {
			worldEpoch++;
			clearVisuals();
		}
		lastLevel = level;
		lastPlayer = player;
		wasAlive = alive;
		boolean ready = level != null && alive && isAllowedScreen(client) && !client.gui.hud.isHidden();
		if (pending != null) {
			if (now >= pending.expiresAt) pending = null;
			else if (ready) {
				Pending next = pending;
				pending = null;
				start(next.id, next.seed, now, client);
			}
		}
		RenderInstance current = renderInstance;
		if (current != null && now - current.startedAt >= ACTIVATION_DURATION) clearActive(false);
	}

	public RenderInstance snapshot() { return renderInstance; }
	public boolean drawingAllowed(Minecraft client) {
		return client.level != null && client.player != null && client.player.isAlive()
				&& isAllowedScreen(client) && !client.gui.hud.isHidden();
	}
	public static boolean readyToStart(Minecraft client) {
		return client.level != null && client.player != null && client.player.isAlive()
				&& isAllowedScreen(client) && !client.gui.hud.isHidden();
	}
	private static boolean isAllowedScreen(Minecraft client) {
		return client.gui.screen() == null || client.gui.screen() instanceof ChatScreen;
	}
	public long worldEpoch() { return worldEpoch; }

	private void start(UUID id, long seed, long now, Minecraft client) {
		activeId = id;
		renderInstance = new RenderInstance(id, seed, now, generation);
		pending = null;
		if (client.player != null) {
			sounds.playLocal(PresentationSoundPayloadV1.Cue.SECRET_TASK);
			client.player.displayItemActivation(new ItemStack(Items.STRUCTURE_VOID));
			BookActivationMarker.track(client.player.itemActivation(), client.player.itemActivation().item());
		}
	}
	private void clearActive(boolean stopSound) {
		if (stopSound) sounds.stopLocal(PresentationSoundPayloadV1.Cue.SECRET_TASK);
		activeId = null;
		renderInstance = null;
		BookActivationMarker.clear();
	}
	private void clearVisuals() { clearActive(true); pending = null; }

	public record RenderInstance(UUID assignmentId, long seed, long startedAt, long generation) { }
	private record Pending(UUID id, long seed, long expiresAt) { }
}
