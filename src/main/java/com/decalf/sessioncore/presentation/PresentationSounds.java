package com.decalf.sessioncore.presentation;

import com.decalf.sessioncore.SessionCore;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundEvent;

/** Registry entries for recipient-local presentation audio. Add new cues here and in sounds.json. */
public final class PresentationSounds {
	public static final String ROLE_SUSPENSE_KEY = "role_suspense";
	public static final String ROLE_REVEAL_KEY = "role_reveal";
	public static final String SECRET_TASK_KEY = "secret_task";

	private static Holder.Reference<SoundEvent> roleSuspense;
	private static Holder.Reference<SoundEvent> roleReveal;
	private static Holder.Reference<SoundEvent> secretTask;
	private static boolean registered;

	private PresentationSounds() { }

	public static void register() {
		if (registered) return;
		roleSuspense = register(ROLE_SUSPENSE_KEY);
		roleReveal = register(ROLE_REVEAL_KEY);
		secretTask = register(SECRET_TASK_KEY);
		registered = true;
	}

	public static Holder<SoundEvent> roleSuspense() { return require(roleSuspense); }
	public static Holder<SoundEvent> roleReveal() { return require(roleReveal); }
	public static Holder<SoundEvent> secretTask() { return require(secretTask); }

	private static Holder.Reference<SoundEvent> register(String path) {
		var id = SessionCore.id(path);
		return Registry.registerForHolder(BuiltInRegistries.SOUND_EVENT, id, SoundEvent.createVariableRangeEvent(id));
	}

	private static Holder<SoundEvent> require(Holder.Reference<SoundEvent> event) {
		if (!registered || event == null) throw new IllegalStateException("Presentation sounds are not registered");
		return event;
	}
}
