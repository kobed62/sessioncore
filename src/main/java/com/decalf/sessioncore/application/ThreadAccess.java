package com.decalf.sessioncore.application;

@FunctionalInterface
public interface ThreadAccess {
	boolean isCurrentThread();
}
