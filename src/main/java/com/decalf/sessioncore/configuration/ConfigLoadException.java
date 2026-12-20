package com.decalf.sessioncore.configuration;

import java.nio.file.Path;
import java.util.Objects;

public final class ConfigLoadException extends RuntimeException {
	private final Path file;
	private final String field;

	public ConfigLoadException(Path file, String field, String reason) {
		super("Invalid SessionCore config " + file + " at " + field + ": " + reason);
		this.file = Objects.requireNonNull(file, "file");
		this.field = Objects.requireNonNull(field, "field");
	}

	public ConfigLoadException(Path file, String field, String reason, Throwable cause) {
		super("Invalid SessionCore config " + file + " at " + field + ": " + reason, cause);
		this.file = Objects.requireNonNull(file, "file");
		this.field = Objects.requireNonNull(field, "field");
	}

	public Path file() {
		return file;
	}

	public String field() {
		return field;
	}
}
