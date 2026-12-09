package dev.aa1k.anabiosis.mixin;

import dev.aa1k.anabiosis.ReplayEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * During an active replay, the region's marker satisfies proximity checks such
 * as monster-spawner activation range, as if a player were AFK at the marker.
 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapMixin {
	@Shadow
	@Final
	ServerLevel level;

	@Inject(method = "anyPlayerCloseEnoughTo", at = @At("RETURN"), cancellable = true)
	private void anabiosis$phantomProximity(BlockPos pos, int range, CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValueZ() && ReplayEngine.phantomPresenceAt(level.dimension(), pos, range)) {
			cir.setReturnValue(true);
		}
	}
}
