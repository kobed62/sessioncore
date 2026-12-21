package com.decalf.sessioncore.configuration;

import com.decalf.sessioncore.domain.SessionSettings;
import com.decalf.sessioncore.domain.task.TaskCatalog;

import java.util.Objects;

/** Current validated defaults and operational settings; an active round pins its own gameplay settings in GameState. */
public record ConfigSnapshot(
		SessionSettings gameplay,
		PresentationSettings presentation,
		StorageSettings storage,
		TaskCatalog taskCatalog
) {
	public ConfigSnapshot {
		Objects.requireNonNull(gameplay, "gameplay");
		Objects.requireNonNull(presentation, "presentation");
		Objects.requireNonNull(storage, "storage");
		Objects.requireNonNull(taskCatalog, "taskCatalog");
	}
}
