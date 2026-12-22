package com.decalf.sessioncore.client.audio;

import com.decalf.sessioncore.SessionCore;
import com.decalf.sessioncore.fabric.network.PresentationSoundPayloadV1;
import com.decalf.sessioncore.presentation.PresentationSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundSource;

/** Local playback adapter for bounded, recipient-only presentation sounds. */
public final class PresentationSoundPlayer {
	private long generation;
	private long highestSequence;

	public void newConnection(long eventGeneration) {
		stopAll();
		generation = eventGeneration;
		highestSequence = 0;
	}

	public void disconnect(long eventGeneration) {
		if (eventGeneration != generation) return;
		stopAll();
		highestSequence = 0;
		generation++;
	}

	public void receive(PresentationSoundPayloadV1 payload, long eventGeneration) {
		if (eventGeneration != generation || payload.sequence() <= highestSequence) return;
		highestSequence = payload.sequence();
		if (payload.operation() == PresentationSoundPayloadV1.Operation.STOP) stop(payload.cue());
		else play(payload.cue());
	}

	public void playLocal(PresentationSoundPayloadV1.Cue cue) {
		play(cue);
	}

	public void stopLocal(PresentationSoundPayloadV1.Cue cue) {
		stop(cue);
	}

	private void play(PresentationSoundPayloadV1.Cue cue) {
		Minecraft client = Minecraft.getInstance();
		if (client.getSoundManager() == null) return;
		client.getSoundManager().stop(soundId(cue), SoundSource.MASTER);
		client.getSoundManager().play(SimpleSoundInstance.forUI(soundEvent(cue), 1.0F, 1.0F));
	}

	private void stop(PresentationSoundPayloadV1.Cue cue) {
		Minecraft.getInstance().getSoundManager().stop(soundId(cue), SoundSource.MASTER);
	}

	private void stopAll() {
		for (PresentationSoundPayloadV1.Cue cue : PresentationSoundPayloadV1.Cue.values()) stop(cue);
	}

	private static net.minecraft.resources.Identifier soundId(PresentationSoundPayloadV1.Cue cue) {
		return switch (cue) {
			case ROLE_SUSPENSE -> SessionCore.id(PresentationSounds.ROLE_SUSPENSE_KEY);
			case ROLE_REVEAL -> SessionCore.id(PresentationSounds.ROLE_REVEAL_KEY);
			case SECRET_TASK -> SessionCore.id(PresentationSounds.SECRET_TASK_KEY);
		};
	}

	private static net.minecraft.core.Holder<net.minecraft.sounds.SoundEvent> soundEvent(
			PresentationSoundPayloadV1.Cue cue) {
		return switch (cue) {
			case ROLE_SUSPENSE -> PresentationSounds.roleSuspense();
			case ROLE_REVEAL -> PresentationSounds.roleReveal();
			case SECRET_TASK -> PresentationSounds.secretTask();
		};
	}
}
