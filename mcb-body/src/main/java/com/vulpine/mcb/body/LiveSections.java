package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.SectionScan;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.HashSet;
import java.util.Set;

/**
 * The loaded chunks of a level for {@link SectionScan}: a section whose palette holds none of the wanted blocks is
 * passed over without reading its cells. Never loads a chunk. Server thread only.
 */
final class LiveSections implements SectionScan.Sections {
    private final ServerLevel level;

    LiveSections(ServerLevel level) { this.level = level; }

    @Override
    public boolean mayHold(Cell section, Set<String> blocks) {
        var chunk = chunk(section.x(), section.z());
        if (chunk == null || section.y() < level.getMinSectionY() || section.y() > level.getMaxSectionY()) return false;
        var wanted = new HashSet<Block>();
        for (String id : blocks) {
            var key = net.minecraft.resources.Identifier.tryParse(id);
            if (key != null) BuiltInRegistries.BLOCK.getOptional(key).ifPresent(wanted::add);
        }
        var cells = chunk.getSection(chunk.getSectionIndexFromSectionY(section.y()));
        return !cells.hasOnlyAir() && cells.maybeHas(state -> wanted.contains(state.getBlock()));
    }

    @Override
    public String block(int x, int y, int z) {
        var chunk = chunk(x >> 4, z >> 4);
        if (chunk == null) return null;
        return BuiltInRegistries.BLOCK.getKey(chunk.getBlockState(new BlockPos(x, y, z)).getBlock()).toString();
    }

    private LevelChunk chunk(int x, int z) {
        return level.getChunkSource().getChunkNow(x, z);
    }
}
