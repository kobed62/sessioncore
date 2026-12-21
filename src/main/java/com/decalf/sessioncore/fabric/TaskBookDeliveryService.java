package com.decalf.sessioncore.fabric;

import com.decalf.sessioncore.domain.Duo;
import com.decalf.sessioncore.domain.GameState;
import com.decalf.sessioncore.domain.SessionPhase;
import com.decalf.sessioncore.domain.task.TaskAssignment;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.WrittenBookContent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Reconciles the accepted task snapshot into one owned written book in personal inventory. */
final class TaskBookDeliveryService {
	private static final int PERSONAL_MAIN_SLOTS = 36;
	private static final String COVER_TITLE = "Secret Task";
	private static final String AUTHOR = "SessionCore";

	Result reconcile(ServerPlayer player, GameState state) {
		Objects.requireNonNull(player, "player");
		Objects.requireNonNull(state, "state");
		if (!player.isAlive() || player.isDeadOrDying()
				|| player.containerMenu != player.inventoryMenu || !player.containerMenu.getCarried().isEmpty()) {
			return Result.retry(null, "player inventory is not safe to edit");
		}

		TaskAssignment assignment = desiredAssignment(player.getUUID(), state);
		ItemStack expected = assignment == null ? ItemStack.EMPTY : buildBook(player.getUUID(), assignment);
		Inventory inventory = player.getInventory();
		List<Integer> ownedSlots = ownedSlots(inventory, player.getUUID());
		if (assignment == null) {
			if (ownedSlots.isEmpty()) return Result.ready(null);
			ownedSlots.forEach(slot -> inventory.setItem(slot, ItemStack.EMPTY));
			finishInventoryMutation(player);
			return Result.ready(null);
		}

		String expectedKey = TaskBookMarker.bookKey(assignment.id(), player.getUUID());
		List<Integer> currentSlots = ownedSlots.stream()
				.filter(slot -> TaskBookMarker.read(inventory.getItem(slot))
						.map(marker -> marker.bookKey().equals(expectedKey)).orElse(false))
				.toList();
		int canonicalSlot;
		if (!currentSlots.isEmpty()) {
			canonicalSlot = currentSlots.getFirst();
		} else if (!ownedSlots.isEmpty()) {
			canonicalSlot = ownedSlots.getFirst();
		} else {
			canonicalSlot = firstEmptyMainSlot(inventory);
			if (canonicalSlot < 0 && inventory.getItem(Inventory.SLOT_OFFHAND).isEmpty()) {
				canonicalSlot = Inventory.SLOT_OFFHAND;
			}
			if (canonicalSlot < 0) return Result.pendingSpace(assignment.id());
		}

		boolean changed = false;
		if (inventory.getItem(canonicalSlot).getCount() != 1
				|| !ItemStack.isSameItemSameComponents(inventory.getItem(canonicalSlot), expected)) {
			inventory.setItem(canonicalSlot, expected);
			changed = true;
		}
		for (int slot : ownedSlots) {
			if (slot != canonicalSlot) {
				inventory.setItem(slot, ItemStack.EMPTY);
				changed = true;
			}
		}
		if (changed) player.getInventory().setChanged();
		player.inventoryMenu.broadcastChanges();
		return Result.ready(assignment.id());
	}

	/** Updates an already distributed book or removes stale books without issuing a new task. */
	Result reconcileExisting(ServerPlayer player, GameState state) {
		Objects.requireNonNull(player, "player");
		Objects.requireNonNull(state, "state");
		if (!player.isAlive() || player.isDeadOrDying()
				|| player.containerMenu != player.inventoryMenu || !player.containerMenu.getCarried().isEmpty()) {
			return Result.retry(null, "player inventory is not safe to edit");
		}
		TaskAssignment assignment = desiredAssignment(player.getUUID(), state);
		if (assignment == null) return reconcile(player, state);
		Inventory inventory = player.getInventory();
		String expectedKey = TaskBookMarker.bookKey(assignment.id(), player.getUUID());
		List<Integer> owned = ownedSlots(inventory, player.getUUID());
		boolean alreadyDistributed = owned.stream().anyMatch(slot -> TaskBookMarker.read(inventory.getItem(slot))
				.map(marker -> marker.bookKey().equals(expectedKey)).orElse(false));
		if (alreadyDistributed) return reconcile(player, state);
		if (!owned.isEmpty()) {
			owned.forEach(slot -> inventory.setItem(slot, ItemStack.EMPTY));
			finishInventoryMutation(player);
		}
		return Result.notDistributed(assignment.id());
	}

	private static TaskAssignment desiredAssignment(UUID playerId, GameState state) {
		if (state.phase() != SessionPhase.ACTIVE && state.phase() != SessionPhase.PAUSED
				&& state.phase() != SessionPhase.ENDED) return null;
		Duo duo = state.duos().values().stream()
				.filter(candidate -> candidate.playerA().equals(playerId) || candidate.playerB().equals(playerId))
				.findFirst().orElse(null);
		if (duo == null) return null;
		TaskAssignment assignment = state.taskAssignmentsByDuo().get(duo.id());
		return assignment != null && assignment.sessionNumber() == state.sessionNumber() ? assignment : null;
	}

	private static ItemStack buildBook(UUID playerId, TaskAssignment assignment) {
		String body = "Task: " + assignment.definition().title() + "\n\n"
				+ assignment.definition().description() + "\n\nSession " + assignment.sessionNumber()
				+ "\nStatus: " + assignment.status().name();
		List<Filterable<Component>> pages = splitPages(body).stream()
				.map(page -> Filterable.<Component>passThrough(Component.literal(page))).toList();
		WrittenBookContent content = new WrittenBookContent(Filterable.passThrough(COVER_TITLE), AUTHOR,
				0, pages, false);
		ItemStack book = new ItemStack(Items.WRITTEN_BOOK);
		book.set(DataComponents.WRITTEN_BOOK_CONTENT, content);
		TaskBookMarker.write(book, playerId, TaskBookMarker.bookKey(assignment.id(), playerId));
		return book;
	}

	private static List<String> splitPages(String body) {
		List<String> pages = new ArrayList<>();
		int start = 0;
		while (start < body.length()) {
			int end = Math.min(start + WrittenBookContent.PAGE_LENGTH, body.length());
			if (end < body.length()) {
				int newline = body.lastIndexOf('\n', end);
				if (newline > start) end = newline + 1;
			}
			pages.add(body.substring(start, end));
			start = end;
		}
		if (pages.isEmpty()) pages.add("");
		return List.copyOf(pages);
	}

	private static List<Integer> ownedSlots(Inventory inventory, UUID playerId) {
		List<Integer> slots = new ArrayList<>();
		for (int slot = 0; slot < PERSONAL_MAIN_SLOTS; slot++) addOwnedSlot(inventory, playerId, slot, slots);
		addOwnedSlot(inventory, playerId, Inventory.SLOT_OFFHAND, slots);
		return slots;
	}

	private static void addOwnedSlot(Inventory inventory, UUID playerId, int slot, List<Integer> slots) {
		ItemStack stack = inventory.getItem(slot);
		if (stack.is(Items.WRITTEN_BOOK)
				&& TaskBookMarker.read(stack).map(marker -> marker.ownerId().equals(playerId)).orElse(false)) {
			slots.add(slot);
		}
	}

	private static int firstEmptyMainSlot(Inventory inventory) {
		for (int slot = 0; slot < PERSONAL_MAIN_SLOTS; slot++) {
			if (inventory.getItem(slot).isEmpty()) return slot;
		}
		return -1;
	}

	private static void finishInventoryMutation(ServerPlayer player) {
		player.getInventory().setChanged();
		player.inventoryMenu.broadcastChanges();
	}

	enum Status { READY, NOT_DISTRIBUTED, PENDING_SPACE, RETRY }

	record Result(Status status, UUID assignmentId, String reason) {
		Result {
			Objects.requireNonNull(status, "status");
		}

		static Result ready(UUID assignmentId) { return new Result(Status.READY, assignmentId, ""); }
		static Result notDistributed(UUID assignmentId) { return new Result(Status.NOT_DISTRIBUTED, assignmentId, ""); }
		static Result pendingSpace(UUID assignmentId) {
			return new Result(Status.PENDING_SPACE, assignmentId, "no free personal inventory slot");
		}
		static Result retry(UUID assignmentId, String reason) { return new Result(Status.RETRY, assignmentId, reason); }
	}
}
