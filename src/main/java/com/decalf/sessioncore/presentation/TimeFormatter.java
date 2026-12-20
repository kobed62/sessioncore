package com.decalf.sessioncore.presentation;

import com.decalf.sessioncore.domain.SessionSettings;

import java.util.Locale;

/** Display-only conversion from authoritative ticks to a non-wrapping ceiling-second clock. */
public final class TimeFormatter {
	private TimeFormatter() { }

	public static String formatRemainingTicks(long remainingTicks) {
		if (remainingTicks < 0) throw new IllegalArgumentException("Remaining ticks cannot be negative");
		long seconds = remainingTicks / SessionSettings.TICKS_PER_SECOND
				+ (remainingTicks % SessionSettings.TICKS_PER_SECOND == 0 ? 0 : 1);
		long hours = seconds / 3_600;
		long minutes = seconds / 60 % 60;
		long secondsPart = seconds % 60;
		return String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, secondsPart);
	}
}
