package com.decalf.sessioncore.presentation;

import com.decalf.sessioncore.domain.GameAction;
import com.decalf.sessioncore.domain.Notice;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NoticeTextTest {
	@Test
	void deathMessageIncludesRoundCauseActualPenaltyAndBalances() {
		Notice notice = Notice.death(UUID.randomUUID(), UUID.randomUUID(), 3, UUID.randomUUID(),
				GameAction.DeathCause.FALL, 100, 80);
		assertEquals("SessionCore | Session 3 | Death (FALL): penalty 20 ticks; duo balance 100 -> 80 ticks.",
				NoticeText.format(notice));
	}

	@Test
	void overflowMessageClearlyStatesHowManyNoticesWereSummarized() {
		Notice notice = new Notice(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 4,
				Notice.Kind.OVERFLOW_SUMMARY, Optional.empty(), Optional.empty(), 0, 0, 0, 12);
		assertEquals("SessionCore | Session 4 | 12 older notice(s) were summarized because your notice backlog was full.",
				NoticeText.format(notice));
	}
}
