package com.decalf.sessioncore.configuration;

import java.util.Objects;

public record PresentationSettings(HudMode hud, boolean useScoreboardTeams) {
	public PresentationSettings {
		Objects.requireNonNull(hud, "hud");
	}
}
