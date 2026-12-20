package com.vulpine.mcb.lab.mixin;

import com.vulpine.mcb.lab.LabRuntime;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Counts the blocks a natural run's subject breaks. */
@Mixin(ServerPlayerGameMode.class)
public abstract class NaturalBreakMixin {
    @Shadow @Final protected ServerPlayer player;

    @Inject(method = "destroyBlock", at = @At("RETURN"))
    private void afterBreak(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        LabRuntime.naturalBreak(player, cir.getReturnValue());
    }
}
