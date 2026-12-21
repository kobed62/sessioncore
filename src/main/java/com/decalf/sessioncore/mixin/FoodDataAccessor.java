package com.decalf.sessioncore.mixin;

import net.minecraft.world.food.FoodData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(FoodData.class)
public interface FoodDataAccessor {
	@Accessor("exhaustionLevel")
	float sessioncore$getExhaustionLevel();

	@Accessor("exhaustionLevel")
	void sessioncore$setExhaustionLevel(float exhaustion);
}
