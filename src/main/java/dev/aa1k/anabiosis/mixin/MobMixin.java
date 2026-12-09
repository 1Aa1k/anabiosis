package dev.aa1k.anabiosis.mixin;

import dev.aa1k.anabiosis.ReplayEngine;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mobs inside an actively-replaying region must not despawn for lack of a real
 * player - the phantom player (the region marker) counts as presence, exactly
 * as if someone were AFK at the farm. Outside active replays this is a no-op.
 */
@Mixin(Mob.class)
public abstract class MobMixin {
	@Inject(method = "checkDespawn", at = @At("HEAD"), cancellable = true)
	private void anabiosis$phantomPreventsDespawn(CallbackInfo ci) {
		Mob self = (Mob) (Object) this;
		if (self.level() instanceof ServerLevel serverLevel
				&& ReplayEngine.phantomPresenceAt(serverLevel.dimension(),
						self.blockPosition(), ReplayEngine.PRESENCE_RANGE)) {
			ci.cancel();
		}
	}
}
