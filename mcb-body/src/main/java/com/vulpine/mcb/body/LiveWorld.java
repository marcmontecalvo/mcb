package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

/**
 * The live server world as mcb-core reads it: every read goes to the loaded chunk, nothing is remembered. A cell in a
 * chunk that is not loaded reads null and is never loaded by the read (a job must not pull chunks in). Outside the
 * build height the game's own answer, void air. Server thread only.
 */
final class LiveWorld implements WorldView {
    private final ServerLevel level;

    LiveWorld(ServerLevel level) { this.level = level; }

    ServerLevel level() { return level; }

    @Override
    public String state(Cell c) {
        var pos = new BlockPos(c.x(), c.y(), c.z());
        if (!level.isInsideBuildHeight(pos)) return StateText.of(Blocks.VOID_AIR.defaultBlockState());
        var chunk = level.getChunkSource().getChunkNow(c.x() >> 4, c.z() >> 4);
        return chunk == null ? null : StateText.of(chunk.getBlockState(pos));
    }
}
