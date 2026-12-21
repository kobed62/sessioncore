package com.decalf.sessioncore.mixin;

import com.decalf.sessioncore.fabric.TaskBookMarker;
import com.mojang.datafixers.util.Pair;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.List;

/** Redacts task-book components from observer-facing equipment change packets. */
@Mixin(LivingEntity.class)
abstract class LivingEntityEquipmentPrivacyMixin {
	@ModifyArg(method = "updatePlayersWithNewEquipment", at = @At(value = "INVOKE", target =
			"Lnet/minecraft/network/protocol/game/ClientboundSetEquipmentPacket;<init>(ILjava/util/List;)V"), index = 1)
	private List<Pair<EquipmentSlot, ItemStack>> sessioncore$redactTaskBookEquipment(
			List<Pair<EquipmentSlot, ItemStack>> equipment) {
		return equipment.stream().map(entry -> TaskBookMarker.hasMarkerKey(entry.getSecond())
				? Pair.of(entry.getFirst(), new ItemStack(Items.WRITTEN_BOOK)) : entry).toList();
	}
}
