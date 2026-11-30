package com.vulpine.mcb.body.mixin;

import com.vulpine.mcb.body.WorldWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every block change to a loaded chunk, for the watched boxes of {@link WorldWatch}. Observes only. */
@Mixin(LevelChunk.class)
public abstract class BlockChangeMixin {
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void mcbbody$changed(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> cir) {
        var old = cir.getReturnValue();
        if (old != null) WorldWatch.changed((LevelChunk) (Object) this, pos, old);
    }
}
