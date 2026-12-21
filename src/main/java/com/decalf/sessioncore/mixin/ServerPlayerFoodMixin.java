package com.decalf.sessioncore.mixin;

import com.decalf.sessioncore.fabric.SharedFoodEvents;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class ServerPlayerFoodMixin {
	@Inject(method = "doTick", at = @At("HEAD"))
	private void sessioncore$beforeFoodTick(CallbackInfo callback) {
		SharedFoodEvents.BEFORE_PLAYER_TICK.invoker().onEvent((ServerPlayer) (Object) this);
	}

	@Inject(method = "doTick", at = @At("TAIL"))
	private void sessioncore$afterFoodTick(CallbackInfo callback) {
		SharedFoodEvents.AFTER_PLAYER_TICK.invoker().onEvent((ServerPlayer) (Object) this);
	}
}
