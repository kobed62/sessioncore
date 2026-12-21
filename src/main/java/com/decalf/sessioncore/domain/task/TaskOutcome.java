package com.decalf.sessioncore.domain.task;

/** Producer-selectable terminal outcomes; VOIDED is reserved for automatic eligibility repair. */
public enum TaskOutcome {
	COMPLETE,
	FAILED
}
