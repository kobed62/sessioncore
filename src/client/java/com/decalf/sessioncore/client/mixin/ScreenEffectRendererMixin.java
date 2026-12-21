package com.decalf.sessioncore.client.mixin;

import com.decalf.sessioncore.client.animation.BookActivationMarker;
import com.decalf.sessioncore.client.animation.BookActivationRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ScreenEffectRenderer.class)
public abstract class ScreenEffectRendererMixin {
	@Redirect(method = "renderItemActivationAnimation", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V"))
	private void sessioncore$renderBookInsteadOfActivationItem(ItemStackRenderState itemState,
			PoseStack pose, SubmitNodeCollector collector, int light, int overlay, int outlineColor) {
		Minecraft client = Minecraft.getInstance();
		if (client.player != null && BookActivationMarker.isBookActivation(client.player.itemActivation())) {
			BookActivationRenderer.submit(pose, collector);
		} else {
			itemState.submit(pose, collector, light, overlay, outlineColor);
		}
	}
}
