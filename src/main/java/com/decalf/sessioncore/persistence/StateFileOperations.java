package com.decalf.sessioncore.persistence;

import java.io.IOException;
import java.nio.file.Path;

interface StateFileOperations {
	boolean exists(Path path) throws IOException;

	byte[] readAllBytes(Path path) throws IOException;

	void writeAndForce(Path path, byte[] contents) throws IOException;

	void atomicReplace(Path source, Path target) throws IOException;

	void forceDirectory(Path directory) throws IOException;
}
