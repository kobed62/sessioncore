package com.decalf.sessioncore.mixin;

import com.decalf.sessioncore.fabric.SharedFoodEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Consumable.class)
abstract class ConsumableFoodMixin {
	@Inject(method = "onConsume", at = @At("TAIL"))
	private void sessioncore$afterConsume(Level level, LivingEntity entity, ItemStack stack,
			CallbackInfoReturnable<ItemStack> callback) {
		if (entity instanceof ServerPlayer player) {
			SharedFoodEvents.AFTER_EAT.invoker().onEvent(player);
		}
	}
}
