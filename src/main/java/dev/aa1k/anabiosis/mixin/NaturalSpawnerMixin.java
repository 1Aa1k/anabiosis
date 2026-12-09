package dev.aa1k.anabiosis.mixin;

import dev.aa1k.anabiosis.ReplayEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Vanilla only spawns a mob at positions 24-128 blocks from a real player.
 * During a replay with no player nearby, evaluate the same rule against the
 * region's marker (the phantom AFK player) instead.
 */
@Mixin(NaturalSpawner.class)
public abstract class NaturalSpawnerMixin {
	@Inject(method = "isRightDistanceToPlayerAndSpawnPoint", at = @At("RETURN"), cancellable = true)
	private static void anabiosis$phantomSpawnDistance(ServerLevel level, ChunkAccess chunk,
			BlockPos.MutableBlockPos pos, double squaredPlayerDistance, CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValueZ() && ReplayEngine.phantomAllowsSpawnAt(level.dimension(), pos.immutable())) {
			cir.setReturnValue(true);
		}
	}
}
