package com.decalf.sessioncore.persistence;

import java.util.Objects;

public final class StateCodecException extends RuntimeException {
	private final Kind kind;
	private final String field;

	public StateCodecException(Kind kind, String field, String message) {
		super(message);
		this.kind = Objects.requireNonNull(kind, "kind");
		this.field = Objects.requireNonNull(field, "field");
	}

	public StateCodecException(Kind kind, String field, String message, Throwable cause) {
		super(message, cause);
		this.kind = Objects.requireNonNull(kind, "kind");
		this.field = Objects.requireNonNull(field, "field");
	}

	public Kind kind() {
		return kind;
	}

	public String field() {
		return field;
	}

	public enum Kind {
		MALFORMED,
		UNSUPPORTED_SCHEMA,
		INVALID_STATE
	}
}
