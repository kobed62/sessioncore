package com.decalf.sessioncore.fabric;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;

/** Private ownership marker for the one canonical task-book projection in a player's inventory. */
public final class TaskBookMarker {
	public static final String MARKER_KEY = "sessioncore:task_book";
	public static final int VERSION = 1;

	private TaskBookMarker() { }

	static String bookKey(UUID assignmentId, UUID playerId) {
		String identity = "sessioncore:task_book:v1:" + assignmentId + ":" + playerId;
		return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
	}

	static void write(ItemStack stack, UUID ownerId, String bookKey) {
		CompoundTag marker = new CompoundTag();
		marker.putInt("version", VERSION);
		marker.putString("owner", ownerId.toString());
		marker.putString("book_key", bookKey);
		CompoundTag root = new CompoundTag();
		root.put(MARKER_KEY, marker);
		stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
	}

	static Optional<Marker> read(ItemStack stack) {
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		if (data == null) return Optional.empty();
		Optional<CompoundTag> markerValue = data.copyTag().getCompound(MARKER_KEY);
		if (markerValue.isEmpty()) return Optional.empty();
		CompoundTag marker = markerValue.orElseThrow();
		if (marker.getInt("version").orElse(-1) != VERSION) return Optional.empty();
		try {
			UUID owner = UUID.fromString(marker.getString("owner").orElse(""));
			UUID key = UUID.fromString(marker.getString("book_key").orElse(""));
			return Optional.of(new Marker(owner, key.toString()));
		} catch (IllegalArgumentException malformed) {
			return Optional.empty();
		}
	}

	public static boolean hasMarkerKey(ItemStack stack) {
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		return data != null && data.copyTag().contains(MARKER_KEY);
	}

	record Marker(UUID ownerId, String bookKey) { }
}
