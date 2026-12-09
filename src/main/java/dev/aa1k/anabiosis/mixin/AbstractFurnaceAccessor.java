package dev.aa1k.anabiosis.mixin;

import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.FuelValues;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(AbstractFurnaceBlockEntity.class)
public interface AbstractFurnaceAccessor {
	@Accessor("items")
	NonNullList<ItemStack> anabiosis$items();

	@Accessor("litTimeRemaining")
	int anabiosis$litTimeRemaining();

	@Accessor("litTimeRemaining")
	void anabiosis$setLitTimeRemaining(int value);

	@Accessor("litTotalTime")
	void anabiosis$setLitTotalTime(int value);

	@Accessor("cookingTimer")
	int anabiosis$cookingTimer();

	@Accessor("cookingTimer")
	void anabiosis$setCookingTimer(int value);

	@Invoker("getBurnDuration")
	int anabiosis$getBurnDuration(FuelValues fuelValues, ItemStack fuel);

	@Invoker("consumeFuel")
	static void anabiosis$consumeFuel(NonNullList<ItemStack> items, ItemStack fuel) {
		throw new AssertionError();
	}
}
