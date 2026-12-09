package dev.aa1k.anabiosis.mixin;

import dev.aa1k.anabiosis.FarmRateRecorder;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.HashMap;
import java.util.Map;

/**
 * Observes items a hopper pushes out, so FarmRateRecorder can learn each farm's
 * real output rate while its chunk is loaded. Snapshot the hopper's 5 slots
 * before ejectItems, diff afterwards; the shrinkage is what left this tick.
 */
@Mixin(HopperBlockEntity.class)
public abstract class HopperBlockEntityMixin {
	@Unique
	private static final ThreadLocal<ItemStack[]> ANABIOSIS$BEFORE = new ThreadLocal<>();

	@Inject(method = "ejectItems", at = @At("HEAD"))
	private static void anabiosis$snapshot(Level level, BlockPos pos, HopperBlockEntity hopper,
			CallbackInfoReturnable<Boolean> cir) {
		if (!(level instanceof ServerLevel)) {
			return;
		}
		ItemStack[] before = new ItemStack[hopper.getContainerSize()];
		for (int i = 0; i < before.length; i++) {
			before[i] = hopper.getItem(i).copy();
		}
		ANABIOSIS$BEFORE.set(before);
	}

	@Inject(method = "ejectItems", at = @At("RETURN"))
	private static void anabiosis$recordMoved(Level level, BlockPos pos, HopperBlockEntity hopper,
			CallbackInfoReturnable<Boolean> cir) {
		ItemStack[] before = ANABIOSIS$BEFORE.get();
		if (before == null) {
			return;
		}
		ANABIOSIS$BEFORE.remove();
		if (!cir.getReturnValue() || !(level instanceof ServerLevel serverLevel)) {
			return;
		}
		Map<Item, Integer> moved = null;
		for (int i = 0; i < before.length; i++) {
			int shrunk = before[i].getCount() - (hopper.getItem(i).is(before[i].getItem())
					? hopper.getItem(i).getCount() : 0);
			if (!before[i].isEmpty() && shrunk > 0) {
				if (moved == null) {
					moved = new HashMap<>();
				}
				moved.merge(before[i].getItem(), shrunk, Integer::sum);
			}
		}
		if (moved != null) {
			FarmRateRecorder.record(serverLevel, pos, moved);
		}
	}
}
