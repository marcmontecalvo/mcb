package com.vulpine.mcb.body.mixin;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The move a body made in its last tick, as the game knows it for a player. A client reports each move and the game reads
 * it for a spear's charge, a sweep and what a throw takes along. A Carpet body has no client, and Carpet answers with its
 * velocity instead: what the ground's drag left of the move, about half of a run (3.1 of 5.6 blocks a second), too slow
 * for a charge to hurt. Only what the body moved in its own tick counts, so a teleport is no move.
 */
@Mixin(ServerPlayer.class)
public abstract class KnownMoveMixin {
    @Shadow private Vec3 lastKnownClientMovement;
    @Unique private Vec3 mcbbody$from;

    @Inject(method = "doTick", at = @At("HEAD"))
    private void mcbbody$before(CallbackInfo ci) {
        if ((Object) this instanceof EntityPlayerMPFake body) mcbbody$from = body.position();
    }

    @Inject(method = "doTick", at = @At("RETURN"))
    private void mcbbody$after(CallbackInfo ci) {
        if ((Object) this instanceof EntityPlayerMPFake body && mcbbody$from != null)
            lastKnownClientMovement = body.position().subtract(mcbbody$from);
    }

    @Inject(method = {"getKnownMovement", "getKnownSpeed"}, at = @At("RETURN"), cancellable = true)
    private void mcbbody$known(CallbackInfoReturnable<Vec3> cir) {
        if ((Object) this instanceof EntityPlayerMPFake body && body.getVehicle() == null)
            cir.setReturnValue(lastKnownClientMovement);
    }
}