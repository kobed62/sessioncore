package com.decalf.sessioncore.client.animation;

import net.minecraft.client.player.ItemActivation;
import net.minecraft.world.item.ItemStack;

/** Identifies the native activation started for a SessionCore book reveal. */
public final class BookActivationMarker {
	private static ItemActivation activation;
	private static ItemStack stack;

	private BookActivationMarker() { }

	public static void track(ItemActivation nextActivation, ItemStack nextStack) {
		clear();
		activation = nextActivation;
		stack = nextStack;
	}

	public static boolean isBookActivation(ItemActivation candidate) {
		return activation == candidate && stack != null && candidate.item() == stack && candidate.isActive();
	}

	public static void clear() {
		if (activation != null && stack != null && activation.item() == stack) activation.reset();
		activation = null;
		stack = null;
	}
}
