package com.decalf.sessioncore.domain.task;

import java.util.Objects;
import java.util.regex.Pattern;

/** Reusable, fully validated task content. Assignments will snapshot this value in M5.2. */
public record TaskDefinition(String id, String title, String description, TriggerSpec trigger,
		long rewardSeconds, long penaltySeconds) {
	public static final int MAX_ID_LENGTH = 64;
	public static final int MAX_TITLE_LENGTH = 80;
	public static final int MAX_DESCRIPTION_LENGTH = 512;
	public static final long MAX_REWARD_SECONDS = 604_800;
	public static final long MAX_PENALTY_SECONDS = 604_800;
	private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9][a-z0-9._-]*");

	public TaskDefinition {
		id = requireText(id, "id", MAX_ID_LENGTH);
		if (!ID_PATTERN.matcher(id).matches()) throw new IllegalArgumentException("Task id has unsupported characters");
		title = requireText(title, "title", MAX_TITLE_LENGTH);
		description = requireText(description, "description", MAX_DESCRIPTION_LENGTH);
		Objects.requireNonNull(trigger, "trigger");
		if (rewardSeconds < 0 || rewardSeconds > MAX_REWARD_SECONDS) {
			throw new IllegalArgumentException("Reward seconds are out of range");
		}
		if (penaltySeconds < 0 || penaltySeconds > MAX_PENALTY_SECONDS) {
			throw new IllegalArgumentException("Penalty seconds are out of range");
		}
	}

	private static String requireText(String value, String field, int maximumLength) {
		Objects.requireNonNull(value, field);
		String normalized = value.strip();
		if (normalized.isEmpty() || normalized.length() > maximumLength) {
			throw new IllegalArgumentException(field + " must contain 1 to " + maximumLength + " characters");
		}
		return normalized;
	}
}
