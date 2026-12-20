package com.decalf.sessioncore.presentation;

import com.decalf.sessioncore.domain.Notice;

import java.util.Objects;

/** Private, historical notice formatting with no live gameplay side effects. */
public final class NoticeText {
	private NoticeText() { }

	public static String format(Notice notice) {
		Objects.requireNonNull(notice, "notice");
		if (notice.kind() == Notice.Kind.OVERFLOW_SUMMARY) {
			return "SessionCore | Session " + notice.sessionNumber() + " | " + notice.omittedCount()
					+ " older notice(s) were summarized because your notice backlog was full.";
		}
		return "SessionCore | Session " + notice.sessionNumber() + " | Death (" + notice.cause().orElseThrow()
				+ "): penalty " + notice.penaltyTicks() + " ticks; duo balance " + notice.balanceBeforeTicks()
				+ " -> " + notice.balanceAfterTicks() + " ticks.";
	}
}
