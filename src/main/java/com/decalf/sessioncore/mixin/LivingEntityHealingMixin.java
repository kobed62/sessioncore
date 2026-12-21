package com.decalf.sessioncore.mixin;

import com.decalf.sessioncore.fabric.SharedHealingEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observes vanilla's two health-healing entry points without putting duo rules in the mixin. */
@Mixin(LivingEntity.class)
abstract class LivingEntityHealingMixin {
	@Unique private float sessioncore$healthBeforeHeal;
	@Unique private float sessioncore$healthBeforeNaturalHeal;

	@Inject(method = "heal", at = @At("HEAD"))
	private void sessioncore$captureHealthBeforeHeal(float amount, CallbackInfo callback) {
		sessioncore$healthBeforeHeal = ((LivingEntity) (Object) this).getHealth();
	}

	@Inject(method = "heal", at = @At("TAIL"))
	private void sessioncore$observeHeal(float amount, CallbackInfo callback) {
		LivingEntity entity = (LivingEntity) (Object) this;
		if (entity instanceof ServerPlayer player && entity.getHealth() > sessioncore$healthBeforeHeal) {
			SharedHealingEvents.AFTER_HEAL.invoker().afterHeal(player, sessioncore$healthBeforeHeal,
					entity.getHealth(), false);
		}
	}

	@Inject(method = "healNaturally", at = @At("HEAD"))
	private void sessioncore$captureHealthBeforeNaturalHeal(float amount, CallbackInfo callback) {
		sessioncore$healthBeforeNaturalHeal = ((LivingEntity) (Object) this).getHealth();
	}

	@Inject(method = "healNaturally", at = @At("TAIL"))
	private void sessioncore$observeNaturalHeal(float amount, CallbackInfo callback) {
		LivingEntity entity = (LivingEntity) (Object) this;
		if (entity instanceof ServerPlayer player && entity.getHealth() > sessioncore$healthBeforeNaturalHeal) {
			SharedHealingEvents.AFTER_HEAL.invoker().afterHeal(player, sessioncore$healthBeforeNaturalHeal,
					entity.getHealth(), true);
		}
	}
}
