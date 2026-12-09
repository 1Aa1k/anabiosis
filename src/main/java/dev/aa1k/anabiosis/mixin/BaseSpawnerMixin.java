package dev.aa1k.anabiosis.mixin;

import dev.aa1k.anabiosis.ReplayEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BaseSpawner;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Monster spawner blocks only run with a player inside their activation range
 * (16 blocks by default). During a replay, the region's marker - the phantom
 * AFK player - satisfies that check, so spawner-based farms fast-forward too.
 */
@Mixin(BaseSpawner.class)
public abstract class BaseSpawnerMixin {
	private static final int SPAWNER_ACTIVATION_RANGE = 16;

	@Inject(method = "isNearPlayer", at = @At("RETURN"), cancellable = true)
	private void anabiosis$phantomNearSpawner(Level level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValueZ() && level instanceof ServerLevel serverLevel
				&& ReplayEngine.phantomPresenceAt(serverLevel.dimension(), pos, SPAWNER_ACTIVATION_RANGE)) {
			cir.setReturnValue(true);
		}
	}
}
