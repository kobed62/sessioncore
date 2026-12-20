package com.decalf.sessioncore.presentation;

import java.util.Objects;

/** Formats the private ActionBar without exposing task or role data. */
public final class PrivateHudText {
	private PrivateHudText() { }

	public static String format(PlayerViewProjection.PrivatePlayerView view) {
		Objects.requireNonNull(view, "view");
		String status = view.faulted() ? "FAULT" : view.phase().name();
		if (view.remainingTicks().isEmpty()) return "SessionCore | " + status;
		return "Life " + view.tier().orElseThrow() + " | "
				+ TimeFormatter.formatRemainingTicks(view.remainingTicks().getAsLong()) + " | " + status;
	}
}
