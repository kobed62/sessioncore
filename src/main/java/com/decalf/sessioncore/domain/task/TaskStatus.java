package com.decalf.sessioncore.domain.task;

/** Terminal and active states available to future task assignments. */
public enum TaskStatus {
	PENDING,
	COMPLETE,
	FAILED,
	VOIDED
}
