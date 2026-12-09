package dev.aa1k.anabiosis.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.PotionBrewing;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(BrewingStandBlockEntity.class)
public interface BrewingStandAccessor {
	@Accessor("items")
	NonNullList<ItemStack> anabiosis$items();

	@Accessor("brewTime")
	int anabiosis$brewTime();

	@Accessor("brewTime")
	void anabiosis$setBrewTime(int value);

	@Accessor("fuel")
	int anabiosis$fuel();

	@Accessor("fuel")
	void anabiosis$setFuel(int value);

	@Invoker("isBrewable")
	static boolean anabiosis$isBrewable(PotionBrewing brewing, NonNullList<ItemStack> items) {
		throw new AssertionError();
	}

	@Invoker("doBrew")
	static void anabiosis$doBrew(Level level, BlockPos pos, NonNullList<ItemStack> items) {
		throw new AssertionError();
	}
}
